package com.lw.modularmachine.blockentity.mmcece.controller;

import com.lw.modularmachine.api.controller.ControllerSnapshot.RecipeThread;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.controller.ControllerExecutionCoordinator;
import com.lw.modularmachine.machine.controller.ControllerRecipeSearch;
import com.lw.modularmachine.machine.controller.ControllerRunState;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.query.ControllerInspection;
import com.lw.modularmachine.machine.controller.query.ControllerThreads;
import com.lw.modularmachine.machine.controller.script.ControllerVisualDataSync;
import com.lw.modularmachine.machine.orientation.ControllerPlacementData;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeCatalogRequest;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionHost;
import com.lw.modularmachine.machine.recipe.execution.RecipeRunEngine;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.FullScanReference;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.ControllerUpgrades;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeRuntimeWork;
import com.lw.modularmachine.machine.upgrade.UpgradeStartState;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class MachineControllerBlockEntity extends ControllerBlockEntity implements RecipeExecutionHost.Ordinary {

    @Override
    public ControllerThreads threadSnapshot() {
        var runs = runningRecipe().map(FrozenRecipeRun::lifecycleSnapshot).stream().toList();

        var threads = List.of(
                new RecipeThread(
                        "main",
                        true,
                        0,
                        upgradeSnapshot().parallelLimit(),
                        Optional.empty(),
                        runs.isEmpty() ? "IDLE" : "RUNNING",
                        recipeRunStatus().name(),
                        0,
                        runs));
        return new ControllerThreads(threads, 0);
    }

    @Override
    public Role controllerRole() {
        return Role.ORDINARY;
    }

    private long conservativeChecks;
    private StructureService.Registration conservativeRegistration;
    private long conservativeRevision = Long.MIN_VALUE;
    private boolean conservativeValidated;
    private MachinePayloads.ControllerStatusPayload lastObserverStatus;
    private final Set<UUID> observerRecipients = new HashSet<>();
    private Tag unsupportedData;
    private final ControllerRunState runState = new ControllerRunState(new RunStateHost());
    private final ControllerUpgrades upgrades = new ControllerUpgrades(this);
    private final UpgradeRuntimeWork runtimeUpgrades = new UpgradeRuntimeWork(this);
    private final ControllerRecipeSearch recipeSearch = new ControllerRecipeSearch(new RecipeSearchHost(), metrics);
    private final ControllerExecutionCoordinator execution = new ControllerExecutionCoordinator(
            runState,
            recipeSearch,
            metrics,
            new ExecutionHost());
    private final MachineComponentManager components = new MachineComponentManager(
            services,
            genericDiscovery,
            energyTransfer,
            upgrades,
            runtimeUpgrades,
            recipeSearch,
            execution);

    private final class ExecutionHost implements ControllerExecutionCoordinator.Host {

        @Override
        public void appearanceChanged() {
            services.appearanceChanged();
        }

        @Override
        public RecipeRunStatus advanceRun(RecipeRunEngine engine, ServerLevel server) {
            return engine.tick(MachineControllerBlockEntity.this, server);
        }

        @Override
        public void broadcastObserverStatus(ServerLevel server) {
            MachineControllerBlockEntity.this.broadcastObserverStatus(server);
        }

        @Override
        public boolean canCommitProduction() {
            return MachineControllerBlockEntity.this.canCommitProduction();
        }
    }

    private final class RunStateHost implements ControllerRunState.Host {

        @Override
        public boolean onServerThread() {
            return level instanceof ServerLevel server && server.getServer().isSameThread();
        }

        @Override
        public boolean current() {
            return schemaSupported() && !structureRemoved() && level.hasChunkAt(worldPosition) && level.getBlockEntity(worldPosition) == MachineControllerBlockEntity.this;
        }

        @Override
        public ResourceLocation machineId() {
            return machineId;
        }

        @Override
        public void requireLoadAllowed() {
            if (level instanceof ServerLevel server && !server.getServer().isSameThread()) {
                throw new IllegalStateException("Controller load outside server thread");
            }
            if (runState.busy() || level instanceof ServerLevel && UpgradeLifecyclePublisher.isDispatchingAny()) {
                throw new IllegalStateException("Cannot reload a recipe transaction");
            }
        }
    }

    private final class RecipeSearchHost implements ControllerRecipeSearch.Host {

        @Override
        public RecipeCatalog catalog(RecipeCatalogRequest request) {
            return MachineRecipeService.catalogFor(MachineControllerBlockEntity.this, request).orElse(null);
        }

        @Override
        public RecipeSearch beginSearch(RecipeCatalog catalog) {
            return RecipeSearch.begin(MachineControllerBlockEntity.this, catalog).orElse(null);
        }

        @Override
        public RecipeSearch beginSearch(RecipeCatalog catalog, RecipeSearch.IndexContinuation continuation) {
            return RecipeSearch.begin(MachineControllerBlockEntity.this, catalog, continuation).orElse(null);
        }

        @Override
        public void started() {
            execution.started();
        }

        @Override
        public BlockPos position() {
            return worldPosition;
        }
    }

    public MachineControllerBlockEntity(BlockPos pos, BlockState state) {
        super(MachineRegistries.CONTROLLER_ENTITY.get(), pos, state);
    }

    @Override
    public void wakeRecipeSearch() {
        if (components.loaded() && level instanceof ServerLevel server) {
            recipeSearch.wakeIdleRetry(server.getGameTime());
            execution.wakeOutput();
            services.appearanceChanged();
        }
    }

    @Override
    public void wakeRecipeSearch(ResourceHatchComponent hatch) {
        if (components.loaded() && level instanceof ServerLevel server) {
            recipeSearch.wakeIdleRetry(server.getGameTime(), hatch.kind());
            if (!hatch.kind().isInput()) {
                execution.wakeOutput();
            }
        }
    }

    @Override
    protected MachineComponentManager machineComponents() {
        return components;
    }

    @Override
    protected boolean startupInProgress() {
        return recipeStartInProgress();
    }

    @Override
    protected void wakeScriptChecks() {
        recipeSearch.wakeScriptChecks(level.getGameTime());
    }

    @Override
    protected void invalidateScriptSearch() {
        recipeSearch.invalidate();
        recipeSearch.wakeRetry(level.getGameTime());
        if (runState.current() == null) {
            execution.invalidate();
        }
    }

    @Override
    protected void prepareMachineLoad() {
        if (runState.current() == null && blueprintMachineId() != null) {
            machineId = blueprintMachineId();
        }
    }

    @Override
    protected void clearRuntime() {
        observerRecipients.clear();
        lastObserverStatus = null;
    }

    @Override
    protected void clearStructureCache() {
        conservativeRegistration = null;
        conservativeRevision = Long.MIN_VALUE;
        conservativeValidated = false;
    }

    @Override
    protected ControllerAppearanceState appearance(ServerLevel server, VerificationState verification) {
        return ControllerAppearance.ordinary(
                verification,
                runState.current() != null,
                recipeRunStatus(),
                signalPaused(),
                energyTransfer.transferred(server.getGameTime()),
                recipeSearch.idleAppearance());
    }

    @Override
    protected void blueprintChanged() {
        PatternProductionService.invalidate(this);
        setChanged();
        if (level instanceof ServerLevel) {
            boolean formed = registration != null && registration.verifier.state() == VerificationState.CONFIRMED;
            genericDiscovery.clear();
            recipeSearch.invalidate();
            recipeSearch.wakeRetry(level.getGameTime());
            var target = blueprintMachineId();
            if (!formed && runState.current() == null && target != null && !target.equals(machineId)) {
                bindMachine(target);
            } else {
                StructureService.selectionChanged(this);
            }
        }
    }

    @Override
    public boolean structureSchemaSupported() {
        return schemaSupported();
    }

    @Override
    public MachineOrientation structureOrientation(ServerLevel server) {
        return MachineControllerBlock.orientationOf(server.getBlockState(worldPosition));
    }

    @Override
    public boolean matchesStructureBlock(BlockState state) {
        return state.getBlock() instanceof MachineControllerBlock && state.is(getBlockState().getBlock());
    }

    public boolean schemaSupported() {
        return unsupportedData == null && sharedDataValid();
    }

    public VerificationState verificationState() {
        if (registration != null) {
            return registration.verifier.state();
        }
        return schemaSupported() && !structureRemoved() && StructureService.definition(machineId) != null && orientationAllowed() ? detachedState : VerificationState.INVALID;
    }

    public VerificationFailure verificationFailure() {
        if (!schemaSupported()) {
            return VerificationFailure.UNSUPPORTED_SCHEMA;
        }
        if (StructureService.definition(machineId) != null && !orientationAllowed()) {
            return VerificationFailure.ORIENTATION_NOT_ALLOWED;
        }
        return registration == null ? (StructureService.definition(
                machineId) == null ? VerificationFailure.UNKNOWN_DEFINITION : detachedFailure) : registration.verifier
                        .failure();
    }

    private boolean orientationAllowed() {
        var definition = StructureService.definition(machineId);
        BlockState state = getBlockState();
        if (level instanceof ServerLevel server) {
            if (!server.getServer().isSameThread()) {
                throw new IllegalStateException("Controller status read outside server thread");
            }
            if (server.hasChunkAt(worldPosition)) {
                state = server.getBlockState(worldPosition);
            }
        }
        return definition != null && state.hasProperty(MachineControllerBlock.FACING) && state.hasProperty(MachineControllerBlock.ROLL) && definition.allows(MachineControllerBlock.orientationOf(state));
    }

    public boolean canCommitStructure() {
        return level instanceof ServerLevel server && registration != null && schemaSupported() && !structureRemoved() && registration.canCommit(server);
    }

    public void refreshUpgradeSources() {
        upgrades.refresh();
    }

    public UpgradeSnapshot upgradeSnapshot() {
        return upgrades.snapshot();
    }

    public boolean upgradeSnapshotCurrent(UpgradeSnapshot expected) {
        return upgrades.current(expected);
    }

    @Override
    public UpgradeRestrictions.Result upgradeRestrictionStatus() {
        return upgrades.restrictions();
    }

    @Override
    public boolean containsUpgradeBusPart(BlockPos position) {
        return upgrades.contains(position);
    }

    @Override
    public boolean publishUpgradeBus(UpgradeBusBlockEntity bus) {
        return upgrades.publishUpgradeBus(bus);
    }

    @Override
    public void withdrawUpgradeBus(UpgradeBusBlockEntity bus) {
        upgrades.withdraw();
    }

    @Override
    public List<UpgradeBusBlockEntity> upgradeCallbackBuses() {
        return upgrades.buses();
    }

    @Override
    public UpgradeStartState upgradeStartState(String threadId) {
        if (!"main".equals(threadId)) {
            return null;
        }

        return new UpgradeStartState("main", machineId, upgrades.current(), null, upgrades.snapshot());
    }

    @Override
    public boolean upgradeRunIdle(String threadId) {
        return "main".equals(threadId) && runState.current() == null;
    }

    @Override
    public List<BlockPos> upgradeBusPositions() {
        return upgrades.positions();
    }

    @Override
    public List<FrozenRecipeRun> upgradeRuns(String threadId) {
        if (!"main".equals(threadId) || runState.current() == null || !canCommitProduction()) {
            return List.of();
        }

        return List.of(runState.current());
    }

    @Override
    public UpgradeRuntimeWork upgradeRuntimeWork() {
        return runtimeUpgrades;
    }

    public long successfulTransfers() {
        return energyTransfer.successfulTransfers();
    }

    public long bindingRebuilds() {
        return energyTransfer.bindingRebuilds();
    }

    public long conservativeChecks() {
        return conservativeChecks;
    }

    public ControllerRunState runState() {
        return runState;
    }

    public Optional<FrozenRecipeRun> runningRecipe() {
        return Optional.ofNullable(runState.current());
    }

    public boolean recipeStartInProgress() {
        return runState.busy();
    }

    public RecipeRunStatus recipeRunStatus() {
        if (runState.current() == null && level instanceof ServerLevel && canCommitStructure() && !upgrades.current()) {
            return upgrades.restrictions().valid() ? RecipeRunStatus.UPGRADE_ERROR : RecipeRunStatus.UPGRADE_CONFLICT;
        }
        if (runState.current() == null && recipeSearch.idleStatus() != RecipeRunStatus.IDLE) {
            return recipeSearch.idleStatus();
        }
        return execution.status();
    }

    public int parallelLimit() {
        if (!(level instanceof ServerLevel server) || registration == null || !registration.canCommit(server)) {
            return 1;
        }
        int hardware = ParallelCapacity.capture(registration, server).limit();
        int base = upgrades.current() ? upgrades.snapshot().parallelLimit() : 1;

        return ParallelCapacity.remaining(registration.pattern.definition, hardware, 0, 0).limit(base);
    }

    @Override
    public Component getDisplayName() {
        if (verificationState() == VerificationState.CONFIRMED) {
            var definition = StructureService.definition(machineId);
            if (definition != null) {
                return Component.translatable(definition.translationKey());
            }
        }
        if (getBlockState().getBlock() instanceof MachineControllerBlock block && block.dedicated() != null) {
            return block.asItem().getName(block.asItem().getDefaultInstance());
        }
        return Component.translatable("block.mmcece.machine_controller");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return player.isSpectator() ? null : new MachineControllerMenu(id, inventory, this);
    }

    public void bindMachine(ResourceLocation id) {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) {
            throw new IllegalStateException("Binding outside server thread");
        }
        Objects.requireNonNull(id, "machine id");
        if (getBlockState().getBlock() instanceof MachineControllerBlock block && block.dedicated() != null && !block.dedicated().machine().equals(id) && !id.equals(blueprintMachineId())) {
            throw new IllegalArgumentException("Dedicated controller needs a blueprint to select another machine");
        }
        if (recipeStartInProgress() || runState.current() != null && !id.equals(machineId)) {
            throw new IllegalStateException("Cannot rebind a paid or starting recipe");
        }
        machineId = id;
        ControllerVisualDataSync.schedule(this);
        setChanged();
        StructureService.register(this);
    }

    @Override
    protected boolean prepareTick(ServerLevel server) {
        if (!server.getServer().isSameThread()) {
            throw new IllegalStateException("Controller tick outside server thread");
        }
        TickOutputWork.beginTick(this, server.getGameTime(), () -> runningRecipe().stream().map(FrozenRecipeRun::runId));
        return true;
    }

    @Override
    protected void discoverMachine(ServerLevel server) {
        if (getBlockState().getBlock() instanceof MachineControllerBlock block && schemaSupported() && runState.current() == null && !UpgradeLifecyclePublisher.isDispatchingAny() && (registration == null || registration.verifier.state() == VerificationState.INVALID)) {
            var found = genericDiscovery.advance(
                    server,
                    worldPosition,
                    structureOrientation(server),
                    blueprintMachineId(),
                    block.dedicated() == null ? null : block.dedicated().machine(),
                    false);
            if (found != null && !found.equals(machineId)) {
                bindMachine(found);
            }
        } else {
            genericDiscovery.pauseCapture();
        }
    }

    @Override
    protected void advanceProduction(ServerLevel server) {
        refreshUpgradeSources();
        if (!productionDeferred(server)) {
            var ticket = registration;
            execution.advance(server, signalPaused());
            if (energyTransfer.advance(server, ticket)) {
                setChanged(); // The ordinary controller persists its transfer counter.
            }
        }
    }

    private void broadcastObserverStatus(ServerLevel server) {
        var nearbyPlayers = new ArrayList<ServerPlayer>();
        var nearby = new HashSet<UUID>();
        for (ServerPlayer player : server.players()) {
            if (player
                    .distanceToSqr(worldPosition.getX() + .5, worldPosition.getY() + .5, worldPosition.getZ() + .5) <= 32 * 32) {
                nearbyPlayers.add(player);
                nearby.add(player.getUUID());
            }
        }
        if (nearbyPlayers.isEmpty()) {
            observerRecipients.clear();
            return;
        }
        var snapshot = ControllerInspection.inspectForMenu(this);
        if (snapshot.isEmpty()) {
            return;
        }
        var payload = MachinePayloads.ControllerStatusPayload.from(snapshot.orElseThrow(), performance());
        for (ServerPlayer player : nearbyPlayers) {
            if (!payload.equals(lastObserverStatus) || !observerRecipients.contains(player.getUUID())) {
                MachineNetwork.sendToPlayer(player, MachinePayloads.STATUS_TYPE, payload);
            }
        }
        observerRecipients.retainAll(nearby);
        observerRecipients.addAll(nearby);
        lastObserverStatus = payload;
    }

    /**
     * Shared structural gate; resource-specific callers must recheck their captured
     * hatches after callbacks.
     */
    public boolean revalidateProduction(StructureService.Registration ticket) {
        if (!(level instanceof ServerLevel server)) {
            return false;
        }
        if (!server.getServer().isSameThread()) {
            throw new IllegalStateException("Production check outside server thread");
        }
        if (ticket == null || registration != ticket || !canCommitProduction()) {
            return false;
        }
        if (MachineConfig.CONSERVATIVE_COMMIT_CHECK.get()) {
            long revision = ticket.verifier.revision();
            if (conservativeRegistration == ticket && conservativeRevision == revision) {
                return conservativeValidated && registration == ticket && canCommitProduction();
            }
            var reference = ticket.pattern.modifierReference(server);
            var full = ticket.pattern.fullScan(server, reference);
            conservativeChecks = addTelemetry(conservativeChecks, full.checks());
            if (full.state() != VerificationState.CONFIRMED) {
                ticket.rejectProof(full.failure(), full.failedIndex(), server.getGameTime());
                conservativeRegistration = ticket;
                conservativeRevision = ticket.verifier.revision();
                conservativeValidated = false;
                return false;
            }
            if (!ticket.verifyModifierReference(server, reference)) {
                conservativeRegistration = ticket;
                conservativeRevision = ticket.verifier.revision();
                conservativeValidated = false;
                return false;
            }
            conservativeRegistration = ticket;
            conservativeRevision = ticket.verifier.revision();
            conservativeValidated = true;
        }
        return registration == ticket && canCommitProduction();
    }

    @Override
    public boolean revalidateStructure(StructureService.Registration registration) {
        return revalidateProduction(registration);
    }

    /**
     * Statistics must not throw after a successful resource transaction; this is
     * never used for revisions.
     */
    private static long addTelemetry(long value, long delta) {
        return Long.MAX_VALUE - value < delta ? Long.MAX_VALUE : value + delta;
    }

    public FullScanReference.Result fullScan() {
        if (!(level instanceof ServerLevel server) || registration == null) {
            throw new IllegalStateException("Unbound controller");
        }
        var ticket = registration;
        return ticket.pattern.fullScan(server);
    }

    public Component statusMessage() {
        String detail = "";
        if (registration != null && registration.verifier.failurePosition() >= 0) {
            detail = registration.pattern.position(registration.verifier.failurePosition()).toShortString();
        }
        return Component.translatable(
                "message.mmcece.controller_status",
                machineId.toString(),
                verificationState().name(),
                verificationFailure().name(),
                detail,
                energyTransfer.successfulTransfers(),
                energyTransfer.bindingRebuilds());
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (recipeStartInProgress()) {
            throw new IllegalStateException("Cannot save an unresolved recipe transaction");
        }
        super.saveAdditional(tag, registries);
        if (unsupportedData != null) {
            tag.put("mmcece", unsupportedData.copy());
            return;
        }
        CompoundTag data = new CompoundTag();
        data.putInt("schema", runState.current() == null ? 1 : 2);
        data.putString("machine", machineId.toString());
        data.putLong("successful_transfers", energyTransfer.successfulTransfers());
        if (runState.current() != null) {
            data.put("run", runState.current().save());
        }
        tag.put("mmcece", data);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (level instanceof ServerLevel server && !server.getServer().isSameThread()) {
            throw new IllegalStateException("Controller load outside server thread");
        }
        if (recipeStartInProgress() || level instanceof ServerLevel && UpgradeLifecyclePublisher.isDispatchingAny()) {
            throw new IllegalStateException("Cannot reload a recipe transaction");
        }
        super.loadAdditional(tag, registries);
    }

    @Override
    protected void restoreProduction(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag data = tag.getCompound("mmcece");
        var parsed = ControllerPlacementData.fromTag(tag);
        if (parsed.opaque()) {
            unsupportedData = tag.get("mmcece").copy();
            runState.load(null, registries);
        } else {
            unsupportedData = null;
            machineId = parsed.machineId();
            energyTransfer.restoreTransfers(data.getLong("successful_transfers"));
            try {
                runState.load(data, registries);
            } catch (RuntimeException invalidRun) {
                unsupportedData = data.copy();
                runState.load(null, registries);
            }
        }
    }

    /**
     * Explicit paid-run whitelist; counters and transient production/structure
     * proofs are never portable.
     */
    public CompoundTag portableData(HolderLookup.Provider registries) {
        CompoundTag root = new CompoundTag();
        saveControllerData(root, registries, true);
        if (unsupportedData != null) {
            root.put("mmcece", unsupportedData.copy());
        } else {
            CompoundTag data = new CompoundTag();
            data.putInt("schema", runState.current() == null ? 1 : 2);
            data.putString("machine", machineId.toString());
            if (runState.current() != null) {
                data.put("run", runState.current().save());
            }
            root.put("mmcece", data);
        }
        return root;
    }
}
