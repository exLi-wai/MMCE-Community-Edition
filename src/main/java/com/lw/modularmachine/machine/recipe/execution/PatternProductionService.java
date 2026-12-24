package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.network.pattern.PatternChanges;
import com.lw.modularmachine.machine.network.pattern.PatternContainerRef;
import com.lw.modularmachine.machine.network.pattern.PatternProviderState;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Internal recipe ownership and per-container source expansion. Cached
 * declarations contain no world authority; every use revalidates the live owner
 * and gateway.
 */
public final class PatternProductionService {

    private static final Map<StructureService.StructureSubject, OwnerState> OWNERS = new WeakHashMap<>();
    private static final Map<PatternProviderBlockEntity, ProviderCache> PROVIDERS = new WeakHashMap<>();
    private static final int MAX_JOB_WATCHES = 256;
    private static final Map<UUID, Map<StructureService.StructureSubject, Boolean>> JOB_WATCHES = new HashMap<>();
    private static Object recipeGeneration = new Object();

    /**
     * A successful publication may change the interpretation of a component or
     * pattern.
     */
    public static void recipesPublished() {
        recipeGeneration = new Object();
    }

    private static final class ProviderCache {

        private final UUID instance;
        private Object decodedGeneration = recipeGeneration;
        private final Map<PatternContainerRef, PatternRecipeDefinition> decoded = new HashMap<>();
        private final Map<StructureService.StructureSubject, Boolean> owners = new WeakHashMap<>();

        private ProviderCache(PatternProviderBlockEntity provider) {
            instance = provider.instanceId();
        }
    }

    private static ProviderCache cache(PatternProviderBlockEntity provider) {
        var cached = PROVIDERS.get(provider);
        if (cached == null || !cached.instance.equals(provider.instanceId())) {
            cached = new ProviderCache(provider);
            PROVIDERS.put(provider, cached);
        }
        return cached;
    }

    static PatternRecipeDefinition decode(PatternProviderBlockEntity provider, PatternProviderState.ContainerMetadata metadata) {
        var cached = cache(provider);
        if (cached.decodedGeneration != recipeGeneration) {
            cached.decoded.clear();
            cached.decodedGeneration = recipeGeneration;
        }
        var existing = cached.decoded.get(metadata.address());
        if (existing != null && existing.definition().equals(metadata.pattern())) {
            return existing;
        }
        var generation = recipeGeneration;
        var decoded = provider.connection().pattern(metadata.pattern().stack(provider.getLevel().registryAccess()))
                .orElse(null);
        if (decoded != null && generation == recipeGeneration && PROVIDERS.get(provider) == cached && provider.instanceId().equals(cached.instance) && provider.state().currentMetadata(metadata.address().slot())
                .map(value -> value.address().equals(metadata.address())).orElse(false)) {
            cached.decoded.keySet().removeIf(address -> address.slot() == metadata.address().slot());
            cached.decoded.put(metadata.address(), decoded);
        }
        return decoded;
    }

    static record ShareId(UUID instance, PatternContainerRef container, UUID job) {}

    private record ProviderShare(PatternContainerRef container, UUID job) {}

    private static final class Changes {

        private static final int MAX_DETAILS = 256;
        private final Map<ProviderShare, Long> shares = new LinkedHashMap<>();
        private final long[] slots = new long[PatternProviderState.SLOT_COUNT];
        private long full;
        private long items;
        private long fluid;
        private long overflow;

        private void merge(long sequence, PatternChanges changes, boolean itemChange, boolean fluidChange, boolean gap) {
            if (itemChange) {
                items = sequence;
            }
            if (fluidChange) {
                fluid = sequence;
            }
            if (gap || changes != null && changes.overflow()) {
                full = sequence;
                shares.clear();
                if (changes != null && changes.overflow()) {
                    overflow = sequence;
                }
            } else if (changes != null) {
                for (var change : changes.details()) {
                    if (change.slotWide()) {
                        int slot = change.address().slot();
                        slots[slot] = sequence;
                        shares.keySet().removeIf(key -> key.container().slot() == slot);
                    } else {
                        shares.put(new ProviderShare(change.address(), change.job()), sequence);
                        if (shares.size() > MAX_DETAILS) {
                            full = sequence;
                            overflow = sequence;
                            shares.clear();
                            break;
                        }
                    }
                }
            }
        }

        private String scope(PatternInputSource.Identity identity, long after) {
            if (overflow > after) {
                return "DETAIL_LIMIT";
            }
            if (full > after) {
                return "PROVIDER";
            }
            if (items > after || fluid > after) {
                return "INDEPENDENT";
            }
            var ref = identity.container();
            if (ref != null) {
                if (slots[ref.slot()] > after) {
                    return "SLOT";
                }
                if (shares.getOrDefault(new ProviderShare(ref, identity.job()), 0L) > after) {
                    return "SHARE";
                }
            }
            return "UNCHANGED";
        }
    }

    private static final class OwnerState {

        private WeakReference<StructureService.Registration> registration = new WeakReference<>(null);
        private long structureRevision = -1;
        private List<Gateway> gateways = List.of();
        private long rotation;
        private long sequence;
        private long selectionChange;
        private long fluidChange;
        private static final int MAX_REPLENISHMENT_SHARES = 256;
        private final Map<ShareId, Long> replenishments = new LinkedHashMap<>();
        private long replenishmentOverflow;
        private Object gatewayToken = new Object();
        private final Map<UUID, Long> jobs = new LinkedHashMap<>();
        private final Map<PatternProviderBlockEntity, Changes> providers = new WeakHashMap<>();

        private void recordSelectionChange(UUID instance, PatternChanges changes, boolean items, boolean fluid, boolean gap) {
            if (fluid) {
                fluidChange = sequence;
            }
            if (items || gap || changes != null && changes.overflow()) {
                selectionChange = sequence;
            } else if (changes != null) {
                for (var change : changes.details()) {
                    if (change.reason() != PatternChanges.Reason.REPLENISH) {
                        selectionChange = sequence;
                        return;
                    }
                    var share = new ShareId(instance, change.address(), change.job());
                    if (!replenishments.containsKey(share) && replenishments.size() == MAX_REPLENISHMENT_SHARES) {
                        replenishments.remove(replenishments.keySet().iterator().next());
                        replenishmentOverflow = sequence;
                    }
                    replenishments.put(share, sequence);
                }
            }
        }
    }

    record Gateway(BlockPos position, String selector) {}

    private record ProviderSelector(PatternProviderBlockEntity provider, String selector) {}

    record LiveGateway(PatternProviderBlockEntity provider, BlockEntity entity, String selector) {}

    /**
     * Captures the current owner and gateway positions without requiring a recipe
     * catalog.
     */
    public static void observe(StructureService.StructureSubject owner) {
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Pattern gateway observation");
        if (!current(owner, level)) {
            invalidate(owner);
            return;
        }
        var state = OWNERS.computeIfAbsent(owner, ignored -> new OwnerState());
        boolean changed = refreshGateways(owner, level, state);
        if (changed) {
            for (var gateway : liveGateways(owner, level, state)) {
                gateway.provider().connection().patternsChanged();
            }
        }
    }

    static boolean hasObservedNoGateways(StructureService.StructureSubject owner) {
        var state = OWNERS.get(owner);
        var registration = owner.structureRegistration();
        return registration != null && state != null && state.registration.get() == registration && state.structureRevision == registration.verifier.revision() && state.gateways.isEmpty();
    }

    /**
     * Only the direct diagnostic/inspection entry point drains all steps
     * synchronously.
     */
    public static List<PatternInputSource> sources(StructureService.StructureSubject owner) {
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return List.of();
        }
        ServerThreadGuard.require(level, "Pattern source inspection");
        if (!current(owner, level)) {
            return List.of();
        }
        var visit = discover(owner, level);
        while (!visit.complete()) {
            visit.advance(Integer.MAX_VALUE);
        }
        while (visit.valid() && !visit.verified()) {
            visit.advanceVerification(Integer.MAX_VALUE, null, null, null, false);
        }
        return visit.current() ? visit.sources() : List.of();
    }

    static PatternSearchSources discover(StructureService.StructureSubject owner, ServerLevel level) {
        ServerThreadGuard.require(level, "Pattern source capture");
        var state = OWNERS.computeIfAbsent(owner, ignored -> new OwnerState());
        refreshGateways(owner, level, state);
        return new PatternSearchSources(owner, level, state.gateways, state.rotation++, state.sequence, state.gatewayToken);
    }

    static boolean sameGateways(StructureService.StructureSubject owner, Object token) {
        var state = OWNERS.get(owner);
        return state != null && state.gatewayToken == token;
    }

    static long sequence(StructureService.StructureSubject owner) {
        var state = OWNERS.get(owner);
        return state == null ? -1 : state.sequence;
    }

    static boolean selectionUnchanged(StructureService.StructureSubject owner, long since, Set<UUID> fluidProviders, Set<ShareId> replenishable) {
        var state = OWNERS.get(owner);
        if (state == null || state.selectionChange > since || state.fluidChange > since && (fluidProviders == null || !fluidProviders.isEmpty() && state.providers.entrySet().stream().anyMatch(
                entry -> entry.getValue().fluid > since && fluidProviders.contains(entry.getKey().instanceId()))) || state.replenishmentOverflow > since) {
            return false;
        }
        return state.replenishments.entrySet().stream()
                .noneMatch(change -> change.getValue() > since && !replenishable.contains(change.getKey()));
    }

    static String scope(StructureService.StructureSubject owner, PatternInputSource source, long after) {
        var state = OWNERS.get(owner);
        if (state == null || after < 0 || after > state.sequence) {
            return "DISCOVERY";
        }
        if (source.job() != null && state.jobs.getOrDefault(source.job(), 0L) > after) {
            return "CPU";
        }
        var changes = state.providers.get(source.provider());
        return changes == null ? "PROVIDER" : changes.scope(source.identity(), after);
    }

    static LiveGateway resolve(ServerLevel level, Gateway gateway) {
        if (!level.hasChunkAt(gateway.position())) {
            return null;
        }
        var entity = level.getBlockEntity(gateway.position());
        var provider = entity instanceof PatternProviderBlockEntity direct ? direct : entity instanceof PatternMirrorBlockEntity mirror ? mirror
                .resolveProvider().orElse(null) : null;
        return provider != null && provider.getLevel() == level && provider.canMutate() ? new LiveGateway(provider, entity, gateway.selector()) : null;
    }

    /**
     * Dynamic availability is still rechecked on a timed retry if a subscription
     * cannot be kept.
     */
    static boolean watchJob(StructureService.StructureSubject owner, UUID id, boolean available) {
        var state = OWNERS.get(owner);
        if (state == null || state.jobs.size() >= MAX_JOB_WATCHES && !state.jobs.containsKey(id)) {
            return false;
        }
        state.jobs.putIfAbsent(id, 0L);
        var previous = JOB_WATCHES.computeIfAbsent(id, ignored -> new WeakHashMap<>()).put(owner, available);
        // A second factory thread can see a CPU transition before the poller.
        // Preserve that change for the first thread's in-flight verification.
        if (previous != null && previous != available) {
            state.selectionChange = ++state.sequence;
            state.jobs.put(id, state.sequence);
        }
        return true;
    }

    static void forgetMissingJobs(StructureService.StructureSubject owner, long sequence, Map<UUID, Boolean> current) {
        var state = OWNERS.get(owner);
        if (state != null && state.sequence == sequence) {
            removeJobs(owner, state, current);
        }
    }

    private static void removeJobs(StructureService.StructureSubject owner, OwnerState state, Map<UUID, Boolean> keep) {
        var ids = state.jobs.keySet().iterator();
        while (ids.hasNext()) {
            var id = ids.next();
            if (keep.containsKey(id)) {
                continue;
            }
            ids.remove();
            var watchers = JOB_WATCHES.get(id);
            if (watchers != null) {
                watchers.remove(owner);
                if (watchers.isEmpty()) {
                    JOB_WATCHES.remove(id);
                }
            }
        }
    }

    /**
     * Called from the existing network observation step, never from a storage
     * lease.
     */
    public static void jobAvailability(UUID id, boolean available, boolean terminal) {
        var watchers = JOB_WATCHES.get(id);
        if (watchers != null && watchers.isEmpty()) {
            JOB_WATCHES.remove(id);
            return;
        }
        if (watchers == null || !terminal && !watchers.containsValue(!available)) {
            return;
        }
        for (var owner : List.copyOf(watchers.keySet())) {
            var state = OWNERS.get(owner);
            if (state == null) {
                watchers.remove(owner);
                continue;
            }
            boolean changed = !Objects.equals(watchers.get(owner), available);
            if (terminal) {
                watchers.remove(owner);
                state.jobs.remove(id);
            } else if (changed) {
                watchers.put(owner, available);
                state.jobs.put(id, state.sequence + 1);
            }
            if (changed || terminal) {
                state.selectionChange = ++state.sequence;
                wake(owner);
            }
        }
        if (watchers.isEmpty()) {
            JOB_WATCHES.remove(id);
        }
    }

    private static void detach(StructureService.StructureSubject owner, OwnerState state) {
        state.gatewayToken = new Object();
        removeJobs(owner, state, Map.of());
        for (var provider : state.providers.keySet()) {
            var cached = PROVIDERS.get(provider);
            if (cached != null) {
                cached.owners.remove(owner);
            }
        }
        state.providers.clear();
    }

    static void attach(StructureService.StructureSubject owner, PatternProviderBlockEntity provider) {
        var state = OWNERS.get(owner);
        if (state != null) {
            state.providers.computeIfAbsent(provider, ignored -> new Changes());
            cache(provider).owners.put(owner, Boolean.TRUE);
        }
    }

    private static boolean current(StructureService.StructureSubject owner, ServerLevel level) {
        var position = owner.structurePosition();
        var registration = owner.structureRegistration();

        return !owner.structureRemoved() && owner.structureSchemaSupported() && level.hasChunkAt(position) && level.getBlockEntity(position) == owner && registration != null && registration.controller == owner && registration.canCommit(level);
    }

    private static boolean refreshGateways(StructureService.StructureSubject owner, ServerLevel level, OwnerState state) {
        var registration = owner.structureRegistration();
        long revision = registration.verifier.revision();
        if (state.registration.get() == registration && state.structureRevision == revision) {
            return false;
        }
        var gateways = new ArrayList<Gateway>();
        for (int index : registration.gatewayParts()) {
            var position = registration.pattern.position(index);
            if (position.equals(owner.structurePosition()) || !level.hasChunkAt(position)) {
                continue;
            }
            var entity = level.getBlockEntity(position);
            if ((entity instanceof PatternProviderBlockEntity || entity instanceof PatternMirrorBlockEntity) && registration.roles().permits(index, level.getBlockState(position).getBlock())) {
                gateways.add(new Gateway(position, registration.roles().part(index).selector()));
            }
        }
        detach(owner, state);
        state.sequence++;
        state.registration = new WeakReference<>(registration);
        state.structureRevision = revision;
        state.gateways = List.copyOf(gateways);

        return true;
    }

    private static List<LiveGateway> liveGateways(StructureService.StructureSubject owner, ServerLevel level, OwnerState state) {
        if (!current(owner, level)) {
            return List.of();
        }
        refreshGateways(owner, level, state);
        var unique = new LinkedHashMap<ProviderSelector, LiveGateway>();
        for (var gateway : state.gateways) {
            var live = resolve(level, gateway);
            if (live != null) {
                attach(owner, live.provider());
                unique.putIfAbsent(new ProviderSelector(live.provider(), live.selector()), live);
            }
        }

        return List.copyOf(unique.values());
    }

    /**
     * Verifies that the provider is still a live gateway in a current formed
     * structure.
     */
    public static boolean isCurrentGateway(PatternProviderBlockEntity provider) {
        if (!(provider.getLevel() instanceof ServerLevel level) || !provider.canMutate()) {
            return false;
        }
        ServerThreadGuard.require(level, "Pattern gateway validation");
        for (var entry : OWNERS.entrySet()) {
            var owner = entry.getKey();
            if (owner.structureLevel() != level || !current(owner, level)) {
                continue;
            }
            for (var gateway : liveGateways(owner, level, entry.getValue())) {
                if (gateway.provider() == provider) {
                    return true;
                }
            }
        }

        return false;
    }

    private static UpgradeSnapshot currentUpgrades(StructureService.StructureSubject owner, String threadId) {
        if (owner instanceof MachineControllerBlockEntity ordinary) {
            var upgrades = ordinary.upgradeSnapshot();
            return ordinary.upgradeSnapshotCurrent(upgrades) ? upgrades : null;
        }
        if (owner instanceof FactoryControllerBlockEntity factory && threadId != null) {
            var thread = factory.scheduler().channel(threadId);
            if (thread == null || !thread.enabled() || factory.scheduler().channels().indexOf(thread) >= factory.maximumBusinessThreads() || !factory.upgradeRestrictionsCurrent()) {
                return null;
            }
            return thread.upgradeSnapshot();
        }

        return null;
    }

    public static void invalidateProvider(PatternProviderBlockEntity provider) {
        if (!(provider.getLevel() instanceof ServerLevel)) {
            return;
        }
        var cached = PROVIDERS.remove(provider);
        if (cached != null) {
            for (var owner : List.copyOf(cached.owners.keySet())) {
                var state = OWNERS.get(owner);
                if (state != null) {
                    state.gatewayToken = new Object();
                    state.providers.remove(provider);
                    removeJobs(owner, state, Map.of());
                    state.sequence++;
                    wake(owner);
                }
            }
        }
    }

    public static void stopped() {
        recipeGeneration = new Object();
        OWNERS.clear();
        PROVIDERS.clear();
        JOB_WATCHES.clear();
    }

    /**
     * Refreshes the owner's gateway snapshot and AE's view when owner state
     * changes.
     */
    public static void invalidate(StructureService.StructureSubject owner) {
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Pattern owner invalidation");
        var state = OWNERS.get(owner);
        if (state == null) {
            return;
        }
        var previous = List.copyOf(state.gateways);
        detach(owner, state);
        state.sequence++;
        boolean ownerCurrent = current(owner, level);
        if (ownerCurrent) {
            refreshGateways(owner, level, state);
        } else {
            OWNERS.remove(owner);
        }
        var gateways = ownerCurrent ? new ArrayList<>(previous) : previous;
        if (ownerCurrent) {
            for (var gateway : state.gateways) {
                if (!gateways.contains(gateway)) {
                    gateways.add(gateway);
                }
            }
        }
        for (var gateway : gateways) {
            if (!level.hasChunkAt(gateway.position())) {
                continue;
            }
            var entity = level.getBlockEntity(gateway.position());
            var provider = entity instanceof PatternProviderBlockEntity direct ? direct : entity instanceof PatternMirrorBlockEntity mirror ? mirror
                    .resolveProvider().orElse(null) : null;
            if (provider != null) {
                if (ownerCurrent && state.gateways.contains(gateway)) {
                    attach(owner, provider);
                }
                provider.connection().patternsChanged();
            }
        }
    }

    public static PatternCompatibilityProof prepareMatch(RecipeExecutionTicket ticket, MachineRecipe recipe, String factoryThread) {
        ticket.requireServerThread();
        var source = ticket.patternSource();
        if (source == null || source.container() == null) {
            return PatternCompatibilityProof.terminal(PatternCompatibilityProof.Status.MATCH);
        }
        if (source.definition() == null || recipe == null) {
            return PatternCompatibilityProof.terminal(PatternCompatibilityProof.Status.NO_MATCH);
        }
        var upgrades = ticket.owner() instanceof MachineControllerBlockEntity ? ticket
                .ordinaryUpgrades() : currentUpgrades(ticket.owner(), factoryThread);

        return upgrades == null ? PatternCompatibilityProof
                .terminal(PatternCompatibilityProof.Status.NO_MATCH) :
                PatternRecipeChecks
                        .prepareMatch(source.definition(), source.selector(), recipe, upgrades, ticket.level().registryAccess());
    }

    /**
     * Each pattern delivery promises one complete native execution. Fixed rows are
     * paid/produced once per run, so combining deliveries into an ordinary
     * aggregate run would not preserve that promise. Factory runs stay separate.
     */
    static int parallelLimit(RecipeExecutionTicket ticket, MachineRecipe recipe, int limit) {
        var source = ticket.patternSource();
        if (!(ticket.owner() instanceof MachineControllerBlockEntity) || source == null || source.container() == null) {
            return limit;
        }
        boolean fixed = recipe.inputs().stream().anyMatch(ItemAmount::parallelUnaffected) || recipe.outputs().stream().anyMatch(ItemAmount::parallelUnaffected) || recipe.fluidInputRequirements().stream().anyMatch(value -> value.parallelUnaffected()) || recipe.fluidOutputRequirements().stream().anyMatch(value -> value.parallelUnaffected());

        return fixed ? Math.min(limit, 1) : limit;
    }

    /**
     * Content changes wake only controllers that currently reference this physical
     * host.
     */
    public static void resourcesChanged(PatternProviderBlockEntity provider) {
        resourcesChanged(provider, null, true, true, true);
    }

    public static void resourcesChanged(PatternProviderBlockEntity provider, PatternChanges changes, boolean items, boolean fluid, boolean gap) {
        if (!(provider.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Pattern resource wakeup");
        var cached = cache(provider);
        if (gap || changes != null && changes.overflow()) {
            cached.decoded.clear();
        } else if (changes != null) {
            for (var change : changes.details()) {
                if (change.reason() == PatternChanges.Reason.PATTERN) {
                    cached.decoded.remove(change.address());
                }
            }
        }
        if (!gap && !items && !fluid && changes != null && provider.state().searchRevision() != changes.revision()) {
            return;
        }
        // Reconcile missing links on load/unknown notifications. Normal commits go
        // through the reverse relation established by observation or discovery.
        if (gap || cached.owners.isEmpty()) {
            for (var entry : OWNERS.entrySet()) {
                var owner = entry.getKey();
                if (owner.structureLevel() == level && current(owner, level)) {
                    liveGateways(owner, level, entry.getValue());
                }
            }
        }
        for (var owner : List.copyOf(cached.owners.keySet())) {
            var state = OWNERS.get(owner);
            if (state == null || owner.structureLevel() != level || !state.providers.containsKey(provider)) {
                cached.owners.remove(owner);
                continue;
            }
            if (gap) {
                state.gatewayToken = new Object();
            }
            state.providers.get(provider).merge(++state.sequence, changes, items, fluid, gap);
            state.recordSelectionChange(cached.instance, changes, items, fluid, gap);
            wake(owner);
        }
    }

    /** Both old and new targets are observed even when one side is unloaded. */
    public static void gatewayChanged(PatternMirrorBlockEntity mirror, boolean connected) {
        if (!(mirror.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Pattern mirror observation");
        for (var entry : OWNERS.entrySet()) {
            var owner = entry.getKey();
            var state = entry.getValue();
            if (owner.structureLevel() == level && state.gateways.stream().anyMatch(gateway -> gateway.position().equals(mirror.getBlockPos()))) {
                detach(owner, state);
                state.sequence++;
                if (connected) {
                    liveGateways(owner, level, state);
                } else {
                    for (var gateway : state.gateways) {
                        if (!gateway.position().equals(mirror.getBlockPos())) {
                            var live = resolve(level, gateway);
                            if (live != null) {
                                attach(owner, live.provider());
                            }
                        }
                    }
                }
                wake(owner);
            }
        }
    }

    private static void wake(StructureService.StructureSubject owner) {
        if (owner instanceof MachineControllerBlockEntity ordinary) {
            ordinary.patternResourcesChanged();
        } else if (owner instanceof FactoryControllerBlockEntity factory) {
            factory.patternResourcesChanged();
        }
    }

    private PatternProductionService() {}
}
