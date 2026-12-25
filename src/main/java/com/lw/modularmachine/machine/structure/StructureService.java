package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.controller.MachineEventPublisher;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.selection.RangedSelectionTask;
import com.lw.modularmachine.machine.structure.StructureLevelState.ScriptCleanup;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionReloadListener;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.gametest.GameTestHooks;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.slf4j.Logger;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Server-thread ownership, one coalesced request per controller, and budgeted
 * immutable generations.
 */
public final class StructureService {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ServerLevel, StructureLevelState> LEVELS = new IdentityHashMap<>();
    private static final int INLINE_PREPARE_PARTS = 512;
    private static final StructureWorkScheduler WORK_SCHEDULER = new StructureWorkScheduler();
    private static final Map<RecipeManager, String> REJECTED_RELOADS = new WeakHashMap<>();
    private static final Map<RecipeManager, PendingDefinitions> PENDING_DEFINITIONS = new WeakHashMap<>();
    private static MinecraftServer definitionOwner;
    private static WeakReference<RecipeManager> startupManager = new WeakReference<>(null);

    private record Catalog(long epoch, Map<ResourceLocation, MachineDefinition> definitions) {}

    private record PendingDefinitions(
                                      MinecraftServer owner,
                                      long baseEpoch,
                                      Map<ResourceLocation, MachineDefinition> definitions) {}

    private static volatile Catalog catalog = new Catalog(0, Map.of());

    static StructureLevelState levelState(ServerLevel level) {
        return LEVELS.get(level);
    }

    private StructureService() {}

    /** Structure work mode shown by the controller panels. */
    public static String workMode() {
        return gameTestMode() ? "INLINE" : "ASYNC";
    }

    public static long definitionEpoch() {
        return catalog.epoch();
    }

    public static MachineDefinition definition(ResourceLocation id) {
        return catalog.definitions().get(id);
    }

    public static Map<ResourceLocation, MachineDefinition> definitionsSnapshot() {
        return catalog.definitions();
    }

    /**
     * Read-only context token; querying it never registers or binds a controller.
     */
    public static long controllerProjectionRevision(StructureSubject controller) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            throw new IllegalArgumentException("Controller context requires a server level");
        }
        ServerThreadGuard.require(level, "Controller context read");
        var state = LEVELS.get(level);
        var anchor = state == null ? null : state.anchors.get(controller.structurePosition().asLong());
        return anchor == null || anchor.controller != controller || !anchor.alive ? -1 : anchor.projectionRevision;
    }

    /** Coarse invalidation for unbound generic discovery, main-thread only. */
    public static long worldRevision(ServerLevel level) {
        ServerThreadGuard.require(level, "Structure revision read");
        return LEVELS.computeIfAbsent(level, ignored -> new StructureLevelState()).revision;
    }

    public static synchronized void replaceDefinitions(Map<ResourceLocation, MachineDefinition> candidate) {
        var server = ServerLifecycleHooks.getCurrentServer();
        replaceDefinitions(server, null, candidate);
    }

    static synchronized void replaceDefinitions(MinecraftServer server, RecipeManager target, Map<ResourceLocation, MachineDefinition> candidate) {
        if (server != null) {
            ServerThreadGuard.require(server, "Definition apply");
        }
        var next = new Catalog(Math.incrementExact(catalog.epoch()), Map.copyOf(candidate));
        definitionOwner = server;
        startupManager = new WeakReference<>(server == null ? target : null);
        catalog = next;
        if (target != null) {
            PENDING_DEFINITIONS.remove(target);
        }
        AsyncStructureWork.clearTemplates();
        // Epoch revocation is immediate; expensive rebuilding is deferred to the level
        // queue.
        for (StructureLevelState state : LEVELS.values()) {
            for (StructureAnchor anchor : List.copyOf(state.anchors.values())) {
                request(anchor.controller, true, true);
            }
        }
    }

    /** Internal staging until the matching machine recipe generation validates. */
    public static synchronized void stageDefinitions(MinecraftServer server, RecipeManager target, Map<ResourceLocation, MachineDefinition> candidate) {
        if (server != null) {
            ServerThreadGuard.require(server, "Definition staging");
        }
        PENDING_DEFINITIONS.put(target, new PendingDefinitions(server, catalog.epoch(), Map.copyOf(candidate)));
    }

    /**
     * Definitions visible to the recipe compiler for this prospective reload only.
     */
    public static synchronized Map<ResourceLocation, MachineDefinition> definitionsSnapshot(RecipeManager target) {
        var pending = PENDING_DEFINITIONS.get(target);
        return pending == null ? catalog.definitions() : pending.definitions();
    }

    /** The epoch the matching candidate generation will receive if committed. */
    public static synchronized long definitionEpoch(RecipeManager target) {
        var pending = PENDING_DEFINITIONS.get(target);
        return pending == null ? catalog.epoch() : Math.incrementExact(pending.baseEpoch());
    }

    /** Commit only after recipe compilation and validation has completed. */
    public static synchronized void commitStagedDefinitions(MinecraftServer server, RecipeManager target) {
        var pending = PENDING_DEFINITIONS.get(target);
        if (pending == null) {
            return;
        }
        if (pending.owner() != server || pending.baseEpoch() != catalog.epoch()) {
            throw new IllegalStateException("Machine definitions changed while the recipe generation was staged");
        }
        replaceDefinitions(server, target, pending.definitions());
        PENDING_DEFINITIONS.remove(target);
    }

    /** Drop a candidate when the matching recipe generation is rejected. */
    public static synchronized void discardStagedDefinitions(RecipeManager target) {
        PENDING_DEFINITIONS.remove(target);
    }

    /** Internal rejection handling for the definition reload listener. */
    public static synchronized boolean keepDefinitionsAfterRejection(MinecraftServer server, RecipeManager target, Throwable failure) {
        if (server == null || definitionOwner != server) {
            return false;
        }
        ServerThreadGuard.require(server, "Definition reload rejection");
        REJECTED_RELOADS.put(target, Objects.toString(failure.getMessage(), failure.getClass().getSimpleName()));
        return true;
    }

    /** The rejection belongs to the recipe manager prepared by this reload. */
    public static synchronized Optional<String> definitionReloadRejection(RecipeManager manager) {
        return Optional.ofNullable(REJECTED_RELOADS.get(manager));
    }

    public static void register(MachineControllerBlockEntity controller) {
        register((StructureSubject) controller);
    }

    public static void register(StructureSubject controller) {
        request(controller, false, false);
    }

    /**
     * Revoke selection-dependent proofs before a blueprint edit can be observed by
     * production.
     */
    public static void selectionChanged(StructureSubject controller) {
        request(controller, true, true);
    }

    static void request(StructureSubject controller, boolean force, boolean resetEpisode) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Structure state accessed");
        StructureLevelState state = LEVELS.computeIfAbsent(level, ignored -> new StructureLevelState());
        long key = controller.structurePosition().asLong();
        StructureAnchor previous = state.anchors.get(key);
        if (!liveController(level, controller)) {
            if (previous != null && previous.controller == controller) {
                removeAnchor(state, previous);
                if (controller instanceof ControllerServices.Host displaced && level.hasChunkAt(controller.structurePosition()) && level.getBlockEntity(controller.structurePosition()) != controller) {
                    displaced.retireMachine();
                }
            }
            return;
        }
        if (previous != null && previous.controller != controller) {
            removeAnchor(state, previous);
            if (previous.controller instanceof ControllerServices.Host displaced) {
                displaced.retireMachine();
            }
        }
        StructureAnchor anchor = state.anchors.computeIfAbsent(key, ignored -> new StructureAnchor(controller));
        if (anchor.turning) {
            return;
        }
        var snapshot = catalog;
        var orientation = controller.structureOrientation(level);
        var definition = snapshot.definitions().get(controller.structureMachineId());
        boolean changed = anchor.epoch != snapshot.epoch() || anchor.definition != definition || anchor.orientation != orientation || !controller.structureMachineId().equals(anchor.machineId) || anchor.schemaSupported != controller.structureSchemaSupported();
        if (!changed && !force) {
            return;
        }
        if (anchor.projectionRevision == 0 || resetEpisode || anchor.epoch != snapshot.epoch() || anchor.orientation != orientation || anchor.schemaSupported != controller.structureSchemaSupported()) {
            anchor.projectionRevision = state.nextProjectionRevision = Math.incrementExact(state.nextProjectionRevision);
        }
        state.scriptCleanup.remove(controller);
        if (anchor.definition != definition || anchor.orientation != orientation) {
            clearDynamicWatches(state, anchor);
        }

        long now = level.getGameTime();
        boolean wasPending = anchor.builder != null || anchor.draft != null || anchor.registration != null && anchor.registration.verifier.state() == VerificationState.PENDING;
        retire(state, anchor.registration);
        retire(state, anchor.draft);
        anchor.builder = null;
        anchor.dynamicPreparation = null;
        anchor.dynamicMatcher = null;
        anchor.layoutDefinition = null;
        anchor.actualRevision = Long.MIN_VALUE;
        anchor.preparing = false;
        anchor.generation = state.nextGeneration = Math.incrementExact(state.nextGeneration);
        anchor.epoch = snapshot.epoch();
        anchor.definition = definition;
        anchor.machineId = controller.structureMachineId();
        anchor.orientation = orientation;
        anchor.schemaSupported = controller.structureSchemaSupported();
        if (!wasPending || resetEpisode) {
            anchor.roundStarted = now;
        }
        controller.attach(null);
        if (!anchor.schemaSupported) {
            fail(state, anchor, VerificationFailure.UNSUPPORTED_SCHEMA, now);
            return;
        }
        if (definition == null) {
            fail(state, anchor, VerificationFailure.UNKNOWN_DEFINITION, now);
            return;
        }
        if (!controller.allowsStructureDefinition(definition)) {
            fail(state, anchor, VerificationFailure.MISMATCH, now);
            return;
        }
        if (!definition.allows(orientation)) {
            fail(state, anchor, VerificationFailure.ORIENTATION_NOT_ALLOWED, now);
            return;
        }
        anchor.failure = VerificationFailure.UNVERIFIED;
        anchor.preparing = true;
        state.enqueue(anchor);
    }

    public static void unregister(MachineControllerBlockEntity controller) {
        unregister((StructureSubject) controller);
    }

    public static void unregister(StructureSubject controller) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Structure state accessed");
        StructureLevelState state = LEVELS.get(level);
        if (state == null) {
            return;
        }
        StructureAnchor anchor = state.anchors.get(controller.structurePosition().asLong());
        if (anchor != null && anchor.controller == controller) {
            removeAnchor(state, anchor);
        }
    }

    public enum TurnResult {
        CHANGED,
        UNCHANGED,
        NOT_ALLOWED,
        STALE_CONTROLLER,
        WRITE_FAILED,
        PERMISSION_DENIED
    }

    /**
     * Resolves the current controller without loading chunks before checking player
     * permissions.
     */
    public static TurnResult reorient(ServerLevel level, BlockPos position, MachineOrientation target, ServerPlayer player) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(position, "position");
        ServerThreadGuard.require(level, "Structure state accessed");
        if (!level.hasChunkAt(position)) {
            return TurnResult.STALE_CONTROLLER;
        }
        var entity = level.getBlockEntity(position);
        if (!(entity instanceof MachineControllerBlockEntity || entity instanceof FactoryControllerBlockEntity) || !(entity instanceof StructureSubject controller)) {
            return TurnResult.STALE_CONTROLLER;
        }

        return reorient(controller, target, player);
    }

    /**
     * Player-facing adapters must use this overload or perform equivalent
     * permission checks.
     */
    public static TurnResult reorient(StructureSubject controller, MachineOrientation target, ServerPlayer player) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            return TurnResult.STALE_CONTROLLER;
        }
        ServerThreadGuard.require(level, "Structure state accessed");
        if (player == null || player.level() != level || player.isSpectator() || !player.getAbilities().mayBuild || !player.canInteractWithBlock(controller.structurePosition(), 0) || !level.mayInteract(player, controller.structurePosition())) {
            return TurnResult.PERMISSION_DENIED;
        }
        return reorient(controller, target);
    }

    /**
     * Trusted server API. It rotates the controller state, never other blocks or
     * inventories.
     */
    public static TurnResult reorient(StructureSubject controller, MachineOrientation target) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            return TurnResult.STALE_CONTROLLER;
        }
        ServerThreadGuard.require(level, "Structure state accessed");
        if (!liveController(level, controller)) {
            return TurnResult.STALE_CONTROLLER;
        }
        var definition = definition(controller.structureMachineId());
        if (target == null || !controller.structureSchemaSupported() || definition == null || !definition.allows(target)) {
            return TurnResult.NOT_ALLOWED;
        }
        var position = controller.structurePosition();
        var before = level.getBlockState(position);
        if (controller.structureOrientation(level) == target) {
            return TurnResult.UNCHANGED;
        }
        register(controller);
        StructureLevelState state = LEVELS.get(level);
        StructureAnchor anchor = state.anchors.get(position.asLong());
        if (anchor == null || anchor.turning) {
            return TurnResult.STALE_CONTROLLER;
        }
        // Revoke before any world callback; standard state-change notifications are
        // coalesced below.
        boolean wasPending = anchor.builder != null || anchor.draft != null || anchor.registration != null && anchor.registration.verifier.state() == VerificationState.PENDING;
        long started = anchor.roundStarted;
        retire(state, anchor.registration);
        retire(state, anchor.draft);
        anchor.builder = null;
        anchor.actualRevision = Long.MIN_VALUE;
        controller.attach(null);
        anchor.turning = true;
        boolean written;
        try {
            written = level.setBlock(position, rotated(before, target), Block.UPDATE_ALL);
        } catch (RuntimeException exception) {
            LOGGER.warn("Controller rotation callback failed at {}", position, exception);
            written = false;
        } finally {
            anchor.turning = false;
            request(controller, true, false);
            if (wasPending && anchor.alive) {
                anchor.roundStarted = started;
            }
        }
        if (!liveController(level, controller)) {
            return TurnResult.STALE_CONTROLLER;
        }
        return written && controller.structureOrientation(level) == target ? TurnResult.CHANGED : TurnResult.WRITE_FAILED;
    }

    private static BlockState rotated(BlockState state, MachineOrientation orientation) {
        return state.getBlock() instanceof FactoryControllerBlock ? FactoryControllerBlock
                .withOrientation(state, orientation) : MachineControllerBlock.withOrientation(state, orientation);
    }

    public static void requestAudit(StructureSubject controller) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Structure state accessed");
        StructureLevelState state = LEVELS.get(level);
        StructureAnchor anchor = state == null ? null : state.anchors.get(controller.structurePosition().asLong());
        if (anchor == null || anchor.controller != controller) {
            register(controller);
            return;
        }
        if (anchor.definition != null && anchor.definition.hasDynamicPatterns()) {
            request(controller, true, false);
            return;
        }
        long now = level.getGameTime();
        if (anchor.registration != null && matchesActual(level, anchor)) {
            StructureChangeRouter.markDirty(state, anchor.registration, -1, true, true, now);
        } else {
            request(controller, true, false);
        }
    }

    /**
     * Shared level work budget; does not allocate a new deadline in child
     * operations.
     */
    public static int advance(ServerLevel level, int budget, int perController, long timeBudgetNanos) {
        ServerThreadGuard.require(level, "Structure state accessed");
        return WORK_SCHEDULER.advance(level, LEVELS.get(level), budget, perController, timeBudgetNanos);
    }

    private static boolean inlinePrepare(MachineDefinition definition) {
        // GameTest servers must not race the shared worker pool: a slow or loaded
        // runner made structure confirmation nondeterministic.
        return gameTestMode() || definition.parts().size() <= INLINE_PREPARE_PARTS;
    }

    static boolean gameTestMode() {
        return GameTestHooks.isGametestServer();
    }

    private static int advanceDynamic(StructureLevelState state, ServerLevel level, StructureAnchor anchor, int budget) {
        if (anchor.dynamicMatcher == null) {
            if (anchor.dynamicPreparation == null) {
                var definition = anchor.definition;
                var origin = anchor.controller.structurePosition();
                var orientation = anchor.orientation;
                anchor.dynamicPreparation = AsyncStructureWork
                        .submit(() -> new DynamicStructureMatcher(definition, origin, orientation));
                if (anchor.dynamicPreparation != null) {
                    anchor.dynamicPreparation.whenComplete((ignored, failure) -> state.ready.add(anchor));
                }
            }
            if (anchor.dynamicPreparation == null || !anchor.dynamicPreparation.isDone()) {
                return 0;
            }
            anchor.dynamicMatcher = anchor.dynamicPreparation.join();
            anchor.dynamicPreparation = null;
            clearDynamicWatches(state, anchor);
        }
        int used = anchor.dynamicWatches.advanceCleanup(
                budget,
                section -> removeDynamicWatch(state.dynamicSections, section, anchor),
                chunk -> removeDynamicWatch(state.dynamicChunks, chunk, anchor));
        if (!anchor.dynamicWatches.ready() || used >= budget) {
            return used;
        }
        used += anchor.dynamicMatcher.advance(level, budget - used, (segment, position, contents) -> {
            long section = SectionPos.asLong(position);
            long chunk = ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section));
            if (!anchor.dynamicWatches.sections().contains(section)) {
                state.dynamicSections.computeIfAbsent(section, ignored -> new ObjectOpenHashSet<>()).add(anchor);
            }
            if (!anchor.dynamicWatches.chunks().contains(chunk)) {
                state.dynamicChunks.computeIfAbsent(chunk, ignored -> new ObjectOpenHashSet<>()).add(anchor);
            }
            anchor.dynamicWatches.add(segment, position, contents);
        });
        if (anchor.dynamicMatcher.complete() && !anchor.dynamicMatcher.matched()) {
            var reason = anchor.dynamicMatcher.failure().reason();
            fail(state, anchor, reason, level.getGameTime());
            if (reason == VerificationFailure.MISMATCH) {
                definiteStructureMismatch(anchor.controller);
            }
        }
        return used;
    }

    private static void removeDynamicWatch(Long2ObjectMap<Set<StructureAnchor>> index, long key, StructureAnchor anchor) {
        var watched = index.get(key);
        if (watched != null && watched.remove(anchor) && watched.isEmpty()) {
            index.remove(key);
        }
    }

    private static void clearDynamicWatches(StructureLevelState state, StructureAnchor anchor) {
        for (long section : anchor.dynamicWatches.sections()) {
            removeDynamicWatch(state.dynamicSections, section, anchor);
        }
        for (long chunk : anchor.dynamicWatches.chunks()) {
            removeDynamicWatch(state.dynamicChunks, chunk, anchor);
        }
        anchor.dynamicWatches.clear();
    }

    /**
     * Internal diagnostic for a dynamic segment that failed before layout
     * publication.
     */
    public static DynamicStructureMatcher.Failure dynamicFailure(StructureSubject controller) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            return null;
        }
        ServerThreadGuard.require(level, "Dynamic structure diagnostic");
        var state = LEVELS.get(level);
        var anchor = state == null ? null : state.anchors.get(controller.structurePosition().asLong());
        return anchor != null && anchor.controller == controller && anchor.dynamicMatcher != null ? anchor.dynamicMatcher
                .failure() : null;
    }

    static int advanceAnchor(StructureLevelState state, ServerLevel level, StructureAnchor anchor, int budget) {
        if (!anchor.needsWork()) {
            return 0;
        }
        if (!matchesActual(level, anchor)) {
            request(anchor.controller, false, false);
            return 0;
        }
        long now = level.getGameTime();
        int used = 0;
        if (anchor.preparing) {
            if (anchor.definition.hasDynamicPatterns() && anchor.layoutDefinition == null) {
                used += advanceDynamic(state, level, anchor, budget);
                if (anchor.dynamicMatcher == null || !anchor.dynamicMatcher.matched() || used >= budget) {
                    return used;
                }
                if (anchor.registration != null) {
                    if (anchor.registration.dynamicLengths().equals(anchor.dynamicMatcher.lengths())) {
                        // Preserve the layout, subscriptions and bindings when only predicates changed.
                        anchor.layoutDefinition = anchor.registration.pattern.definition;
                        anchor.preparing = false;
                    } else {
                        retire(state, anchor.registration);
                        anchor.generation = state.nextGeneration = Math.incrementExact(state.nextGeneration);
                        anchor.controller.attach(null);
                    }
                }
            }
            if (anchor.preparing && anchor.builder == null) {
                long started = anchor.roundStarted;
                if (anchor.definition.hasDynamicPatterns()) {
                    var source = anchor.definition;
                    var lengths = anchor.dynamicMatcher.lengths();
                    var origin = anchor.controller.structurePosition();
                    var orientation = anchor.orientation;
                    anchor.builder = AsyncStructureWork
                            .prepare(source, lengths, origin, orientation, pattern -> new PreparedStructure(pattern, started));
                    if (anchor.builder != null) {
                        anchor.builder.whenComplete((ignored, failure) -> state.ready.add(anchor));
                    }
                } else if (inlinePrepare(anchor.definition)) {
                    anchor.draft = new Registration(
                            anchor,
                            new PreparedStructure(
                                    new CompiledStructure(anchor.definition, anchor.controller.structurePosition(), anchor.orientation),
                                    started));
                    anchor.preparing = false;
                    used++;
                } else {
                    anchor.builder = AsyncStructureWork.prepare(
                            anchor.definition,
                            anchor.controller.structurePosition(),
                            anchor.orientation,
                            pattern -> new PreparedStructure(pattern, started));
                    var builder = anchor.builder;
                    if (builder != null) {
                        builder.whenComplete((ignored, failure) -> state.ready.add(anchor));
                    }
                }
            }
            if (anchor.builder != null && anchor.builder.isDone() && anchor.retired == null) {
                anchor.draft = new Registration(anchor, anchor.builder.join());
                anchor.layoutDefinition = anchor.draft.pattern.definition;
                anchor.builder = null;
                anchor.preparing = false;
                used++;
            }
        }
        if (anchor.draft != null && anchor.retired == null) {
            Registration draft = anchor.draft;
            while (used < budget && draft.subscribed < draft.sections.size()) {
                long section = draft.sections.getLong(draft.subscribed++);
                state.sections.computeIfAbsent(section, ignored -> new ObjectOpenHashSet<>()).add(draft);
                long chunk = ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section));
                state.chunks.computeIfAbsent(chunk, ignored -> new ObjectOpenHashSet<>()).add(draft);
                draft.chunkReferences.mergeInt(chunk, 1, Integer::sum);
                used++;
            }
            if (used < budget && draft.subscribed == draft.sections.size()) {
                if (!matchesActual(level, anchor)) {
                    request(anchor.controller, false, false);
                    return used;
                }
                anchor.registration = draft;
                anchor.draft = null;
                draft.published = true;
                anchor.controller.attach(draft);
                if (!draft.pattern.chunksAvailable(level)) {
                    draft.verifier.unavailable(now);
                }
                used++;
            }
        }
        Registration registration = anchor.registration;
        if (registration != null && used < budget && registration.verifier.state() == VerificationState.PENDING) {
            used += registration.snapshotWork.advance(level, budget - used, now);
        }
        if (registration != null && registration.valid && registration.verifier.canCommit() && registration.modifiers.canCommit() && used < budget && !registration.visuals.colorsComplete()) {
            used += registration.visuals.advanceColors(level, budget - used);
        }
        if (registration != null && used < budget && registration.canCommit(level) && !registration.visuals.visibilityComplete()) {
            used += registration.visuals.advanceVisibility(level, budget - used);
        }
        if (registration != null && registration.visuals.hasVisibility()) {
            registration.visuals.setVisibilityActive(registration.canCommit(level));
        }
        if (registration != null && used < budget) {
            used += registration.visuals.advanceWorking(level, budget - used);
        }
        PatternProductionService.observe(anchor.controller);
        refreshAppearance(anchor.controller);
        MachineEventPublisher.observeStructure(anchor.controller);
        return used;
    }

    static void fail(StructureLevelState state, StructureAnchor anchor, VerificationFailure failure, long now) {
        retire(state, anchor.registration);
        retire(state, anchor.draft);
        anchor.builder = null;
        anchor.dynamicPreparation = null;
        anchor.preparing = false;
        anchor.failure = failure;
        anchor.controller.failPreparation(failure);
    }

    static void retire(StructureLevelState state, Registration registration) {
        if (registration == null || !registration.valid) {
            return;
        }
        registration.valid = false;
        registration.visuals.working(false);
        registration.visuals.resetVisibility();
        registration.snapshotWork.discard();
        registration.verifier.rejectProof(VerificationFailure.STALE_BINDING, -1, registration.owner.roundStarted);
        StructureAnchor owner = registration.owner;
        if (owner.registration == registration) {
            owner.registration = null;
        }
        if (owner.draft == registration) {
            owner.draft = null;
        }
        if (registration.subscribed > 0) {
            if (owner.retired != null && owner.retired != registration) {
                throw new IllegalStateException("Multiple retired subscription generations");
            }
            owner.retired = registration;
            state.queue.add(registration);
        }
    }

    static int clean(StructureLevelState state, Registration registration, int budget) {
        int used = 0;
        if (registration.controller.structureLevel() instanceof ServerLevel level) {
            used += registration.visuals.advanceWorking(level, budget);
        }
        while (used < budget && registration.cleaned < registration.subscribed) {
            long section = registration.sections.getLong(registration.cleaned++);
            Set<Registration> watched = state.sections.get(section);
            if (watched != null) {
                watched.remove(registration);
                if (watched.isEmpty()) {
                    state.sections.remove(section);
                }
            }
            long chunk = ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section));
            int remaining = registration.chunkReferences.getOrDefault(chunk, 0) - 1;
            if (remaining <= 0) {
                registration.chunkReferences.remove(chunk);
                Set<Registration> chunkWatchers = state.chunks.get(chunk);
                if (chunkWatchers != null) {
                    chunkWatchers.remove(registration);
                    if (chunkWatchers.isEmpty()) {
                        state.chunks.remove(chunk);
                    }
                }
            } else {
                registration.chunkReferences.put(chunk, remaining);
            }
            used++;
        }
        if (registration.cleaned < registration.subscribed || !registration.visuals.workingComplete()) {
            state.queue.add(registration);
        } else {
            if (registration.owner.retired == registration) {
                registration.owner.retired = null;
                state.enqueue(registration.owner);
            }
        }
        return used;
    }

    private static void removeAnchor(StructureLevelState state, StructureAnchor anchor) {
        state.scriptCleanup.remove(anchor.controller);
        state.anchors.remove(anchor.controller.structurePosition().asLong(), anchor);
        anchor.alive = false;
        state.queue.remove(anchor);
        clearDynamicWatches(state, anchor);
        retire(state, anchor.registration);
        retire(state, anchor.draft);
        anchor.builder = null;
        anchor.dynamicPreparation = null;
        anchor.preparing = false;
        anchor.controller.failPreparation(VerificationFailure.UNVERIFIED);
    }

    private static boolean liveController(ServerLevel level, StructureSubject controller) {
        return !controller.structureRemoved() && controller.structureLevel() == level && level.hasChunkAt(controller.structurePosition()) && level.getBlockEntity(controller.structurePosition()) == controller && controller.matchesStructureBlock(level.getBlockState(controller.structurePosition()));
    }

    static void refreshAppearance(StructureSubject controller) {
        if (controller instanceof MachineControllerBlockEntity ordinary) {
            ordinary.refreshAppearanceState();
        } else if (controller instanceof FactoryControllerBlockEntity factory) {
            factory.refreshAppearanceState();
        }
    }

    /**
     * Presentation work uses the existing registration work queue and never grants
     * production authority.
     */
    public static void updateWorkingComponents(StructureSubject controller, boolean working) {
        if (!(controller.structureLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Structure working appearance");
        var registration = controller.structureRegistration();
        var state = LEVELS.get(level);
        if (registration != null && state != null && liveController(level, controller)) {
            registration.visuals.working(working);
            state.enqueue(registration.owner);
        }
    }

    static void definiteStructureMismatch(StructureSubject controller) {
        if (!MachineConfig.cleanCustomDataOnStructureFailure() || !(controller.structureLevel() instanceof ServerLevel level) || !liveController(level, controller)) {
            return;
        }
        var state = LEVELS.get(level);
        if (state != null && !clearScriptState(controller)) {
            var anchor = state.anchors.get(controller.structurePosition().asLong());
            if (anchor != null) {
                var registration = anchor.registration;
                state.scriptCleanup.put(
                        controller,
                        new ScriptCleanup(
                                MachineControllerScriptDataService.revision(controller),
                                anchor,
                                anchor.generation,
                                registration,
                                registration == null ? -1 : registration.verifier.revision()));
            }
        }
    }

    private static boolean clearScriptState(StructureSubject controller) {
        if (controller instanceof MachineControllerBlockEntity ordinary) {
            return ordinary.clearControllerScriptState() || ordinary.scriptState().isEmpty();
        }
        if (controller instanceof FactoryControllerBlockEntity factory) {
            return factory.clearControllerScriptState() || factory.scriptState().isEmpty();
        }

        return true;
    }

    static int advanceScriptCleanup(StructureLevelState state, ServerLevel level, int budget, long deadline) {
        int used = 0;
        int visits = Math.min(budget, state.scriptCleanup.size());
        while (used < visits && System.nanoTime() < deadline) {
            var iterator = state.scriptCleanup.entrySet().iterator();
            var pending = iterator.next();
            var controller = pending.getKey();
            var cleanup = pending.getValue();
            iterator.remove();
            used++;
            var anchor = state.anchors.get(controller.structurePosition().asLong());
            if (!MachineConfig.cleanCustomDataOnStructureFailure() || !liveController(level, controller) || MachineControllerScriptDataService.revision(controller) != cleanup.scriptRevision() || anchor != cleanup.anchor() || anchor.generation != cleanup.generation() || anchor.registration != cleanup.registration() || anchor.registration != null && (anchor.registration.verifier.revision() != cleanup.structureRevision() || anchor.registration.verifier.failure() != VerificationFailure.MISMATCH) || anchor.registration == null && anchor.failure != VerificationFailure.MISMATCH) {
                continue;
            }
            if (!clearScriptState(controller)) {
                state.scriptCleanup.put(controller, cleanup);
            }
        }

        return used;
    }

    static boolean matchesActual(ServerLevel level, StructureAnchor anchor) {
        StructureLevelState state = LEVELS.get(level);
        if (state == null) {
            return false;
        }
        if (anchor.actualRevision == state.revision) {
            return anchor.actual;
        }
        var current = catalog;
        boolean result = anchor.alive && liveController(level, anchor.controller) && anchor.epoch == current.epoch() && anchor.definition == current.definitions().get(anchor.controller.structureMachineId()) && anchor.schemaSupported == anchor.controller.structureSchemaSupported() && anchor.controller.structureMachineId().equals(anchor.machineId) && anchor.orientation == anchor.controller.structureOrientation(level);
        anchor.actualRevision = state.revision;
        anchor.actual = result;
        return result;
    }

    public static int pendingWorkCount(MachineControllerBlockEntity controller) {
        if (!(controller.getLevel() instanceof ServerLevel level)) {
            return 0;
        }
        ServerThreadGuard.require(level, "Structure state accessed");
        StructureLevelState state = LEVELS.get(level);
        if (state == null) {
            return 0;
        }
        int count = 0;
        for (StructureWork work : state.queue) {
            if (work instanceof StructureAnchor anchor && anchor.controller == controller || work instanceof Registration registration && registration.controller == controller) {
                count++;
            }
        }
        return count;
    }

    @SubscribeEvent
    public static void addReloadListener(AddReloadListenerEvent event) {
        event.addListener(new MachineDefinitionReloadListener(event.getServerResources().getRecipeManager()));
    }

    @SubscribeEvent
    public static synchronized void onServerAboutToStart(ServerAboutToStartEvent event) {
        var server = event.getServer();
        // World loading completes the initial reload before a server instance exists.
        var manager = server.getRecipeManager();
        var pending = PENDING_DEFINITIONS.get(manager);
        if (pending != null && pending.owner() == null) {
            PENDING_DEFINITIONS.put(manager, new PendingDefinitions(server, pending.baseEpoch(), pending.definitions()));
        }
        if (startupManager.get() == manager) {
            definitionOwner = server;
        }
        startupManager.clear();
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level) {
            StructureChangeRouter.chunkChanged(level, event.getChunk().getPos(), true);
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            RangedSelectionTask.chunkUnloaded(level, event.getChunk().getPos());
            StructureChangeRouter.chunkChanged(level, event.getChunk().getPos(), false);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            StructureLevelState state = LEVELS.remove(level);
            if (state != null) {
                state.clear();
            }
        }
    }

    @SubscribeEvent
    public static synchronized void onServerStopped(ServerStoppedEvent event) {
        RangedSelectionTask.stop();
        var retiring = List.copyOf(LEVELS.values());
        LEVELS.clear();
        retiring.forEach(StructureLevelState::clear);
        AsyncStructureWork.stop();
        REJECTED_RELOADS.clear();
        PENDING_DEFINITIONS.clear();
        if (definitionOwner == event.getServer()) {
            catalog = new Catalog(Math.incrementExact(catalog.epoch()), Map.of());
            definitionOwner = null;
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            // Internal time slicing protects the server; work can revisit the same
            // controller while time remains instead of imposing a per-tick count cap.
            advance(level, Integer.MAX_VALUE, 512, 3_000_000L);
        }
    }

    public interface StructureSubject {

        BlockPos structurePosition();

        Level structureLevel();

        ResourceLocation structureMachineId();

        boolean structureSchemaSupported();

        default boolean allowsStructureDefinition(MachineDefinition definition) {
            return true;
        }

        boolean structureRemoved();

        default void wakeRecipeSearch() {}

        default void wakeRecipeSearch(ResourceHatchComponent hatch) {
            wakeRecipeSearch();
        }

        MachineOrientation structureOrientation(ServerLevel level);

        boolean matchesStructureBlock(BlockState state);

        void attach(Registration registration);

        void failPreparation(VerificationFailure failure);

        boolean revalidateStructure(Registration registration);

        Registration structureRegistration();
    }

    public static final class Registration implements StructureWork {

        public final StructureSubject controller;
        public final CompiledStructure pattern;
        public final IncrementalVerifier verifier;
        final StructureModifierTracker modifiers;
        private StructureRoles roles;
        private final int[] parallelParts, gatewayParts, upgradeParts;
        final StructureAnchor owner;
        private final long epoch, generation;
        private final LongList sections;
        private final Long2IntMap chunkReferences = new Long2IntOpenHashMap();
        boolean valid = true;
        private boolean published;
        private int subscribed, cleaned;
        final StructureVisualState visuals;
        private long conservativeModifierRevision = Long.MIN_VALUE;
        private boolean conservativeModifiersValidated;
        final StructureSnapshotWork snapshotWork = new StructureSnapshotWork(this);

        private Registration(StructureAnchor owner, PreparedStructure prepared) {
            var pattern = prepared.pattern;
            this.owner = owner;
            controller = owner.controller;
            this.pattern = pattern;
            visuals = new StructureVisualState(this);
            epoch = owner.epoch;
            generation = owner.generation;
            sections = new LongArrayList(pattern.sections());
            verifier = prepared.verifier;
            modifiers = prepared.modifiers;
            roles = prepared.roles;
            parallelParts = prepared.parallelParts;
            gatewayParts = prepared.gatewayParts;
            upgradeParts = prepared.upgradeParts;
        }

        public StructureRoles roles() {
            return roles;
        }

        void publishRoles(StructureRoles next) {
            roles = next;
        }

        public int[] gatewayParts() {
            return gatewayParts.clone();
        }

        public int[] upgradeParts() {
            return upgradeParts.clone();
        }

        public int[] parallelParts() {
            return parallelParts.clone();
        }

        /** Lengths frozen by this immutable structure generation. */
        public Map<String, Integer> dynamicLengths() {
            return pattern.definition.dynamicLengths();
        }

        public long generation() {
            return generation;
        }

        public long epoch() {
            return epoch;
        }

        public List<RecipeModifier> activeRecipeModifiers(ServerLevel level) {
            if (!canCommit(level)) {
                throw new IllegalStateException("Structure modifier proof is not current");
            }

            return modifiers.rules();
        }

        /** Observational snapshot only; it does not acquire production authority. */
        public List<String> activeModifierIds(ServerLevel level) {
            if (!currentForObservation(level)) {
                return List.of();
            }

            return modifiers.activeIds();
        }

        public List<RecipeModifier> observedRecipeModifiers(ServerLevel level) {
            return currentForObservation(level) ? modifiers.rules() : List.of();
        }

        public boolean verifyModifierReference(ServerLevel level, StructureModifierTracker.Reference reference) {
            if (!canCommit(level) || !reference.belongsTo(pattern.modifierPlan()) || reference.failure() != VerificationFailure.NONE) {
                return false;
            }
            if (!modifiers.sameGroups(reference) || !roles.matches(reference)) {
                var state = LEVELS.get(level);
                StructureChangeRouter.markDirty(state, this, -1, true, true, level.getGameTime());
                return false;
            }

            return true;
        }

        public boolean revalidateModifiers(ServerLevel level) {
            if (!canCommit(level)) {
                return false;
            }
            if (pattern.definition.structureModifiers().isEmpty() || !MachineConfig.CONSERVATIVE_COMMIT_CHECK.get()) {
                return true;
            }
            long revision = verifier.revision();
            if (conservativeModifierRevision == revision) {
                return conservativeModifiersValidated && canCommit(level);
            }
            var reference = pattern.modifierReference(level);
            var full = pattern.fullScan(level, reference);
            if (full.state() != VerificationState.CONFIRMED) {
                modifiers.markAllDirty(level.getGameTime());
                rejectProof(full.failure(), full.failedIndex(), level.getGameTime());
                conservativeModifierRevision = verifier.revision();
                conservativeModifiersValidated = false;
                return false;
            }
            boolean validReference = verifyModifierReference(level, reference);
            conservativeModifierRevision = verifier.revision();
            conservativeModifiersValidated = validReference;
            return validReference;
        }

        /**
         * Internal proof revocation also immediately restores the visual components.
         */
        public void rejectProof(VerificationFailure failure, int failedIndex, long now) {
            if (controller.structureLevel() instanceof ServerLevel level) {
                ServerThreadGuard.require(level, "Structure proof rejected");
            }
            visuals.suspendVisibility();
            verifier.rejectProof(failure, failedIndex, now);
            if (failure == VerificationFailure.MISMATCH && failedIndex >= 0) {
                definiteStructureMismatch(controller);
            }
            refreshAppearance(controller);
        }

        public boolean canCommit(ServerLevel level) {
            ServerThreadGuard.require(level, "Structure state accessed");
            return !RecipeLifecyclePublisher.isDispatching() && currentForObservation(level);
        }

        /**
         * Current confirmed proofs for immutable queries, including read-only
         * callbacks.
         */
        public boolean currentForObservation(ServerLevel level) {
            ServerThreadGuard.require(level, "Structure state accessed");
            StructureLevelState state = LEVELS.get(level);
            return valid && published && !owner.preparing && epoch == catalog.epoch() && verifier.canCommit() && modifiers.canCommit() && controller.structureSchemaSupported() && controller.allowsStructureDefinition(pattern.definition) && state != null && state.anchors.get(controller.structurePosition().asLong()) == owner && owner.registration == this && owner.generation == generation && matchesActual(level, owner) && pattern.definition.id().equals(controller.structureMachineId()) && pattern.definition.sourceDefinition() == catalog.definitions().get(controller.structureMachineId()) && pattern.orientation == owner.orientation && pattern.chunksAvailable(level);
        }
    }
}
