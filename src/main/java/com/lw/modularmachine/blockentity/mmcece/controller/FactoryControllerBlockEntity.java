package com.lw.modularmachine.blockentity.mmcece.controller;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.controller.ControllerSnapshot.RecipeThread;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.query.ControllerThreads;
import com.lw.modularmachine.machine.controller.script.ControllerVisualDataSync;
import com.lw.modularmachine.machine.factory.FactoryExecutionCoordinator;
import com.lw.modularmachine.machine.factory.FactorySearchCoordinator;
import com.lw.modularmachine.machine.factory.FactoryUpgradeSources;
import com.lw.modularmachine.machine.factory.run.FactoryRunCoordinator;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunState;
import com.lw.modularmachine.machine.factory.thread.FactoryScheduler;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeCatalogRequest;
import com.lw.modularmachine.machine.recipe.command.ControllerCommandState;
import com.lw.modularmachine.machine.recipe.execution.CompletionOutputWork;
import com.lw.modularmachine.machine.recipe.execution.FactoryOutputEngine;
import com.lw.modularmachine.machine.recipe.execution.FactoryParallelResourceCommitter;
import com.lw.modularmachine.machine.recipe.execution.FactoryParallelStarter;
import com.lw.modularmachine.machine.recipe.execution.FactoryRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.FactoryRunResourceCommitter;
import com.lw.modularmachine.machine.recipe.execution.FactoryRunResourceResult;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.PatternRunSources;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionHost;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.execution.RecipeTickPreparation;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeRuntimeWork;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;
import com.lw.modularmachine.machine.upgrade.UpgradeStartState;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions.Result;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class FactoryControllerBlockEntity extends ControllerBlockEntity implements RecipeExecutionHost.Factory {

    @Override
    public ControllerThreads threadSnapshot() {
        var threads = scheduler().channels().stream()
                .map(
                        thread -> new RecipeThread(
                                thread.threadId(),
                                thread.enabled(),
                                thread.priority(),
                                thread.parallelIntent(),
                                Optional.ofNullable(thread.lockedRecipe()),
                                thread.state().name(),
                                thread.reason().name(),
                                thread.revision(),
                                runSet(thread.threadId()).runs().stream().map(FrozenRecipeRun::lifecycleSnapshot).toList()))
                .toList();
        var definition = StructureService.definition(machineId());
        int extra = definition == null ? 0 : scheduler().extraThreads(definition.factoryPreset());
        return new ControllerThreads(threads, extra);
    }

    @Override
    public Role controllerRole() {
        return Role.FACTORY;
    }

    private static final int FACTORY_SCHEMA = 8;
    private final RecipeExecutionTicket.TickCache tickResourceTickets = new RecipeExecutionTicket.TickCache();

    public RecipeExecutionTicket.TickCache tickResourceTickets() {
        return tickResourceTickets;
    }

    private final FactoryThreadConfiguration threadConfiguration = addComponent(new FactoryThreadConfiguration(
            new ThreadConfigurationHost()));
    private boolean persistentStateValid = true;
    private CompoundTag opaqueFactoryState;
    private final FactorySearchCoordinator searchCoordinator = new FactorySearchCoordinator(
            threadConfiguration,
            new SearchHost());
    private final FactoryRunState runState = new FactoryRunState(threadConfiguration, new RunStateHost());
    private final FactoryUpgradeSources upgrades = new FactoryUpgradeSources(
            this,
            threadConfiguration,
            new UpgradeSourcesHost());
    private final UpgradeRuntimeWork runtimeUpgrades = new UpgradeRuntimeWork(this);
    private final FactoryRunCoordinator runCoordinator = new FactoryRunCoordinator(
            threadConfiguration,
            runState,
            new RunHost());
    private final FactoryExecutionCoordinator execution = new FactoryExecutionCoordinator(
            threadConfiguration,
            upgrades,
            runCoordinator,
            searchCoordinator,
            metrics,
            new ExecutionHost());

    private final MachineComponentManager components = new MachineComponentManager(
            services,
            genericDiscovery,
            energyTransfer,
            upgrades,
            runtimeUpgrades,
            runCoordinator,
            execution);

    private final class ExecutionHost implements FactoryExecutionCoordinator.Host {

        @Override
        public void appearanceChanged() {
            services.appearanceChanged();
        }

        @Override
        public RecipeCatalog catalog() {
            return MachineRecipeService.catalogFor(FactoryControllerBlockEntity.this).orElse(null);
        }

        @Override
        public VerificationState verificationState() {
            return FactoryControllerBlockEntity.this.verificationState();
        }

        @Override
        public boolean persistentStateValid() {
            return persistentStateValid;
        }
    }

    private final class UpgradeSourcesHost implements FactoryUpgradeSources.Host {

        @Override
        public long occupancyRevision() {
            return runState.occupancyRevision();
        }

        @Override
        public boolean confirmed() {
            return verificationState() == VerificationState.CONFIRMED;
        }

        @Override
        public boolean idle(String threadId) {
            return runSet(threadId).isEmpty();
        }

        @Override
        public boolean persistentStateValid() {
            return persistentStateValid;
        }

        @Override
        public void markChanged() {
            setChanged();
        }

        @Override
        public void invalidateSearch() {
            searchCoordinator.invalidate();
        }

        @Override
        public void invalidateSearch(String threadId, long tick) {
            searchCoordinator.invalidateThread(threadId, tick);
        }
    }

    public FactoryUpgradeSources upgrades() {
        return upgrades;
    }

    @Override
    public boolean publishUpgradeBus(UpgradeBusBlockEntity bus) {
        return upgrades.publishUpgradeBus(bus);
    }

    @Override
    public void withdrawUpgradeBus(UpgradeBusBlockEntity bus) {
        upgrades.withdrawUpgradeBus(bus);
    }

    @Override
    public boolean containsUpgradeBusPart(BlockPos position) {
        return upgrades.containsUpgradeBusPart(position);
    }

    @Override
    public List<BlockPos> upgradeBusPositions() {
        return upgrades.upgradeBusPositions();
    }

    @Override
    public List<UpgradeBusBlockEntity> upgradeCallbackBuses() {
        return upgrades.upgradeCallbackBuses();
    }

    @Override
    public List<UpgradeBusBlockEntity> upgradeLifecycleBuses() {
        return upgrades.upgradeLifecycleBuses();
    }

    @Override
    public Result upgradeRestrictionStatus() {
        return upgrades.upgradeRestrictionStatus();
    }

    public boolean upgradeRestrictionsCurrent() {
        return upgrades.upgradeRestrictionsCurrent();
    }

    private void requireUpgradeThread() {
        if (!(level instanceof ServerLevel server)) {
            throw new IllegalStateException("Factory upgrade sources require a server level");
        }
        ServerThreadGuard.require(server, "Factory upgrade sources accessed");
    }

    private final class RunHost implements FactoryRunCoordinator.Host {

        @Override
        public boolean confirmed() {
            return canCommitProduction();
        }

        @Override
        public HolderLookup.Provider registries() {
            return level.registryAccess();
        }

        @Override
        public long gameTime() {
            return level.getGameTime();
        }

        @Override
        public boolean bindingsCurrent(FrozenRecipeRun run) {
            return canCommitProduction() && run.matchesBindings(registration) && PatternRunSources.available(FactoryControllerBlockEntity.this, run);
        }

        @Override
        public boolean beforeTick(String threadId, List<FrozenRecipeRun> runs) {
            // The coordinator checks the immutable run set after any script callback.
            // The selected free/paid path validates the bindings before advancing it.
            return runtimeUpgrades.prepareRecipeTick(threadId, runs) == RecipeTickPreparation.Status.ALLOWED;
        }

        @Override
        public boolean mayHaveUpgradeTickWork() {
            return upgrades.mayHaveTickWork();
        }

        @Override
        public boolean completionOutputsReady(List<FrozenRecipeRun> runs) {
            return CompletionOutputWork.prepare(FactoryControllerBlockEntity.this, runs);
        }

        @Override
        public FactoryRunResourceResult tickParallel(String threadId, FactoryRunSet set) {
            return FactoryParallelResourceCommitter.tick(FactoryControllerBlockEntity.this, threadId, set);
        }

        @Override
        public FactoryRunResourceResult tickSingle(String threadId, FrozenRecipeRun run) {
            return FactoryRunResourceCommitter.tick(FactoryControllerBlockEntity.this, threadId, run);
        }

        @Override
        public FactoryOutputEngine.Result advanceOutput(FactoryOutputEngine engine, String threadId, FactoryRunSet set) {
            if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) {
                throw new IllegalStateException("Factory output planning outside server thread");
            }
            return engine.advance(FactoryControllerBlockEntity.this, threadId, set);
        }

        @Override
        public void advanced(String threadId, List<FrozenRecipeRun> before, List<FrozenRecipeRun> after) {
            RecipeLifecyclePublisher.advanced(FactoryControllerBlockEntity.this, threadId, before, after);
        }

        @Override
        public void markChanged() {
            setChanged();
        }
    }

    private final class RunStateHost implements FactoryRunState.Host {

        @Override
        public void requireThread() {
            requireUpgradeThread();
        }

        @Override
        public void requireLoadAllowed() {
            if (level instanceof ServerLevel server) {
                ServerThreadGuard.require(server, "Factory load");
                if (UpgradeLifecyclePublisher.isDispatchingAny() || !runState.startingThreads().isEmpty()) {
                    throw new IllegalStateException("Factory load during an active upgrade callback or startup");
                }
            }
        }

        @Override
        public void refreshUpgrades() {
            upgrades.refreshSnapshot();
        }

        @Override
        public boolean validSources() {
            return persistentStateValid && upgrades.valid();
        }

        @Override
        public boolean startAllowed(String threadId) {
            return threadStartAllowed(threadId);
        }

        @Override
        public boolean upgradesMatch(FactoryThreadState thread) {
            return upgrades.appliedTo(thread);
        }

        @Override
        public int parallelLimit(String threadId) {
            return effectiveParallelLimit(threadId);
        }

        @Override
        public boolean recipeAllowed(String threadId, ResourceLocation recipeId, RecipeExecutionOptions options) {
            return recipeThreadAllowed(threadId, recipeId, options);
        }
    }

    private final class SearchHost implements FactorySearchCoordinator.Host {

        @Override
        public boolean available() {
            return canCommitProduction() && upgrades.valid();
        }

        @Override
        public long gameTime() {
            return level.getGameTime();
        }

        @Override
        public boolean hasRuns(String threadId) {
            return !runSet(threadId).isEmpty();
        }

        @Override
        public boolean startAllowed(String threadId) {
            return threadStartAllowed(threadId);
        }

        @Override
        public RecipeSearch beginSearch(String threadId, RecipeCatalog catalog, Set<String> allowed, RecipeSearch.LockedRestart restart, RecipeSearch.IndexContinuation continuation, RecipeCatalogRequest request) {
            return RecipeSearch
                    .beginFactory(FactoryControllerBlockEntity.this, threadId, catalog, allowed, restart, continuation, request)
                    .orElse(null);
        }

        @Override
        public int parallelLimit(String threadId) {
            return effectiveParallelLimit(threadId);
        }

        @Override
        public int maximumUpgradeRuns() {
            return UpgradeStartCosts.maxRuns(FactoryControllerBlockEntity.this);
        }

        @Override
        public MachineRecipe definitionForStart(RecipeStartPlan plan) {
            return MachineRecipeService.definitionForStart(FactoryControllerBlockEntity.this, plan).orElse(null);
        }

        @Override
        public FactoryRecipeStarter.Result startSingle(String threadId, RecipeStartPlan plan, int workBudget) {
            return FactoryRecipeStarter.start(FactoryControllerBlockEntity.this, threadId, plan, workBudget);
        }

        @Override
        public FactoryParallelStarter.Result startParallel(String threadId, RecipeStartPlan plan, int count, int workBudget) {
            return FactoryParallelStarter.commit(FactoryControllerBlockEntity.this, threadId, plan, count, workBudget);
        }
    }

    private final class ThreadConfigurationHost implements FactoryThreadConfiguration.Host {

        @Override
        public void requireThread() {
            requireUpgradeThread();
        }

        @Override
        public void requireUpdateThread() {
            if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) {
                throw new IllegalStateException("Factory thread update outside server thread");
            }
        }

        @Override
        public boolean persistentStateValid() {
            return persistentStateValid;
        }

        @Override
        public boolean current() {
            return !structureRemoved() && level.hasChunkAt(worldPosition) && level.getBlockEntity(worldPosition) == FactoryControllerBlockEntity.this;
        }

        @Override
        public boolean dispatching() {
            return UpgradeLifecyclePublisher.isDispatching(FactoryControllerBlockEntity.this);
        }

        @Override
        public ResourceLocation machineId() {
            return machineId;
        }

        @Override
        public boolean acceptsMachine(ResourceLocation machine) {
            return !(getBlockState().getBlock() instanceof FactoryControllerBlock block) || block.dedicated() == null || block.dedicated().machine().equals(machine) || Objects.equals(machine, blueprintMachineId());
        }

        @Override
        public void bindMachine(ResourceLocation machine) {
            FactoryControllerBlockEntity.this.bindMachine(machine);
        }

        @Override
        public boolean hasPaidRuns() {
            return !runState.view().isEmpty();
        }

        @Override
        public boolean hasPaidRuns(String threadId) {
            return !runSet(threadId).isEmpty();
        }

        @Override
        public boolean hasStartingThreads() {
            return !runState.startingThreads().isEmpty();
        }

        @Override
        public boolean threadBusy(String threadId) {
            return hasPaidRuns(threadId) || runState.startingThreads().contains(threadId);
        }

        @Override
        public int maximumThreads() {
            return maximumBusinessThreads();
        }

        @Override
        public FactoryThreadPreset.LockStatus recipeLockStatus(ResourceLocation machine, String threadId, ResourceLocation recipe) {
            var server = ((ServerLevel) level).getServer();
            long revision = MachineRecipeService.publicationRevision(server);
            var status = MachineRecipeService.recipeLockStatus(server, machine, threadId, recipe);
            // Resolving the live recipe manager can publish a staged reload.
            return revision == MachineRecipeService
                    .publicationRevision(server) ? status : FactoryThreadPreset.LockStatus.UNAVAILABLE;
        }

        @Override
        public void beforeInstall() {
            PatternProductionService.invalidate(FactoryControllerBlockEntity.this);
        }

        @Override
        public void installed() {
            searchCoordinator.invalidate();
            runCoordinator.invalidateOutput();
            upgrades.configurationInstalled();
            setChanged();
        }

        @Override
        public void threadChanged(String threadId) {
            searchCoordinator.invalidateThread(threadId, level.getGameTime());
        }

        @Override
        public void markChanged() {
            setChanged();
        }
    }

    @Override
    protected void blueprintChanged() {
        PatternProductionService.invalidate(this);
        setChanged();
        if (level instanceof ServerLevel) {
            boolean formed = registration != null && registration.verifier.state() == VerificationState.CONFIRMED;
            genericDiscovery.clear();
            searchCoordinator.invalidate();
            var target = blueprintMachineId();
            if (!formed && target != null && !target.equals(machineId) && threadConfiguration.configureMachine(target) == ConfigurationResult.SUCCESS) {
                return;
            }
            StructureService.selectionChanged(this);
        }
    }

    public FactoryControllerBlockEntity(BlockPos pos, BlockState state) {
        super(MachineRegistries.FACTORY_CONTROLLER_ENTITY.get(), pos, state);
    }

    @Override
    public void wakeRecipeSearch() {
        if (components.loaded()) {
            searchCoordinator.wakeRetries();
            runCoordinator.wakeOutputs();
            services.appearanceChanged();
        }
    }

    @Override
    public void wakeRecipeSearch(ResourceHatchComponent hatch) {
        if (components.loaded()) {
            searchCoordinator.wakeRetries(hatch);
            if (!hatch.kind().isInput()) {
                runCoordinator.wakeOutputs();
            }
        }
    }

    @Override
    protected MachineComponentManager machineComponents() {
        return components;
    }

    @Override
    protected boolean startupInProgress() {
        return !runState.startingThreads().isEmpty();
    }

    @Override
    protected void wakeScriptChecks() {
        searchCoordinator.wakeScriptChecks();
    }

    @Override
    protected void invalidateScriptSearch() {
        searchCoordinator.invalidate();
    }

    @Override
    protected void prepareMachineLoad() {
        if (blueprintMachineId() != null && !blueprintMachineId().equals(machineId)) {
            threadConfiguration.configureMachine(blueprintMachineId());
        }
    }

    @Override
    protected void clearRuntime() {
        tickResourceTickets.clear();
        runState.clearStarts();
    }

    public FactoryScheduler scheduler() {
        return threadConfiguration.scheduler();
    }

    public int threadCount() {
        return threadConfiguration.scheduler().channels().size();
    }

    public int maximumBusinessThreads() {
        requireUpgradeThread();
        var definition = StructureService.definition(machineId);

        return definition == null ? MachineConfig.defaultFactoryMaxThreads() : definition.maximumFactoryThreads();
    }

    private boolean threadStartAllowed(String threadId) {
        if (!canCommitProduction() || runSet(threadId).hasRejectedEntries()) {
            return false;
        }
        var definition = StructureService.definition(machineId);
        var preset = definition == null ? FactoryThreadPreset.defaults() : definition.factoryPreset();
        var occupied = new HashSet<>(runState.startingThreads());
        for (var entry : runState.view().entrySet()) {
            if (!entry.getValue().isEmpty()) {
                occupied.add(entry.getKey());
            }
        }

        return threadConfiguration.scheduler().startAllowed(preset, threadId, occupied, maximumBusinessThreads());
    }

    /** Internal start admission; existing paid runs keep their admitted thread. */
    public boolean recipeThreadAllowed(String threadId, ResourceLocation recipeId, RecipeExecutionOptions options) {
        requireUpgradeThread();
        var thread = threadId == null ? null : threadConfiguration.scheduler().channel(threadId);
        if (threadId == null || recipeId == null || options == null || thread == null || !thread.enabled() || FactoryThreadPreset
                .lockStatus(machineId, threadId, recipeId, options) != FactoryThreadPreset.LockStatus.ALLOWED || thread.lockedRecipe() != null && !thread.lockedRecipe().equals(recipeId)) {
            return false;
        }
        if (options.maxThreads() == 0) {
            return true;
        }
        int occupied = 0;
        for (var entry : runState.view().entrySet()) {
            if (!entry.getKey().equals(threadId) && entry.getValue().containsRecipe(recipeId)) {
                occupied++;
            }
        }
        return occupied < options.maxThreads();
    }

    public boolean persistentStateValid() {
        return persistentStateValid && sharedDataValid();
    }

    @Override
    public boolean scriptStateEditingAllowed() {
        return super.scriptStateEditingAllowed() && !UpgradeLifecyclePublisher.isDispatchingAny();
    }

    public VerificationState verificationState() {
        if (registration != null) {
            return registration.verifier.state();
        }
        return persistentStateValid && StructureService.definition(machineId) != null && orientationAllowed() ? detachedState : VerificationState.INVALID;
    }

    public VerificationFailure verificationFailure() {
        if (!persistentStateValid) {
            return VerificationFailure.UNSUPPORTED_SCHEMA;
        }
        if (StructureService.definition(machineId) == null) {
            return VerificationFailure.UNKNOWN_DEFINITION;
        }
        if (!orientationAllowed()) {
            return VerificationFailure.ORIENTATION_NOT_ALLOWED;
        }
        return registration == null ? detachedFailure : registration.verifier.failure();
    }

    public boolean canCommitStructure() {
        return level instanceof ServerLevel server && patternRunSources().valid() && registration != null && registration.canCommit(server);
    }

    public void bindMachine(ResourceLocation id) {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) {
            throw new IllegalStateException("Binding outside server thread");
        }
        if (getBlockState().getBlock() instanceof FactoryControllerBlock block && block.dedicated() != null && !block.dedicated().machine().equals(id) && !id.equals(blueprintMachineId())) {
            throw new IllegalArgumentException("Dedicated factory needs a blueprint to select another machine");
        }
        if (id == null || !persistentStateValid) {
            throw new IllegalArgumentException("Invalid factory machine binding");
        }
        if (UpgradeLifecyclePublisher.isDispatchingAny() || !runState.startingThreads().isEmpty() || !runState.view().isEmpty() && !id.equals(machineId)) {
            throw new IllegalStateException("Factory binding during an active callback or startup");
        }
        machineId = id;
        ControllerVisualDataSync.schedule(this);
        upgrades.clearDiscovery();
        runCoordinator.invalidateOutput();
        searchCoordinator.invalidate();
        setChanged();
        StructureService.register(this);
    }

    @Override
    protected void clearStructureCache() {
        tickResourceTickets.clear();
    }

    @Override
    protected ControllerAppearanceState appearance(ServerLevel server, VerificationState verification) {
        if (verification == VerificationState.CONFIRMED) {
            if (signalPaused()) {
                return ControllerAppearanceState.PAUSED;
            }
            if (energyTransfer.transferred(server.getGameTime())) {
                return ControllerAppearanceState.RUNNING;
            }
        }
        return ControllerAppearance
                .factory(verification, threadConfiguration.scheduler().channels(), runState.view(), upgrades.valid());
    }

    @Override
    public boolean revalidateStructure(StructureService.Registration registration) {
        return level instanceof ServerLevel server && this.registration == registration && registration != null && canCommitProduction() && registration.revalidateModifiers(server) && this.registration == registration && canCommitProduction();
    }

    @Override
    public long threadConfigurationRevision() {
        return threadConfiguration.revision();
    }

    @Override
    public long threadConfigurationRevision(String threadId) {
        return threadConfiguration.searchRevision(threadId);
    }

    @Override
    public UpgradeSnapshot patternUpgrades(String threadId) {
        requireUpgradeThread();
        var thread = threadId == null ? null : scheduler().channel(threadId);
        if (thread == null || !thread.enabled() || scheduler().channels().indexOf(thread) >= maximumBusinessThreads() || !upgradeRestrictionsCurrent()) {
            return null;
        }
        return thread.upgradeSnapshot();
    }

    @Override
    public void warnRunFailure(String threadId, String stage, RuntimeException failure) {
        runCoordinator.warnFailure(threadId, stage, getBlockPos(), failure);
    }

    public FactoryThreadConfiguration threadConfiguration() {
        return threadConfiguration;
    }

    public FactoryRunCoordinator runCoordinator() {
        return runCoordinator;
    }

    public FactoryRunState runState() {
        return runState;
    }

    public Optional<FrozenRecipeRun> run(String threadId) {
        var set = runState.view().get(threadId);
        return set == null || set.runs().isEmpty() ? Optional.empty() : Optional.of(set.runs().get(0));
    }

    public FactoryRunSet runSet(String threadId) {
        return runState.runSet(threadId);
    }

    public int effectiveParallelLimit(String threadId) {
        var thread = threadConfiguration.scheduler().channel(threadId);
        if (thread == null) {
            return 1;
        }
        return parallelAllowance().limit(thread.parallelLimit(), thread.parallelIntent());
    }

    public ParallelCapacity.Allowance parallelAllowance() {
        var definition = StructureService.definition(machineId);
        if (definition == null) {
            return ParallelCapacity.Allowance.UNAVAILABLE;
        }
        if (!definition.parallelizable()) {
            return ParallelCapacity.Allowance.SINGLE;
        }
        if (!(level instanceof ServerLevel server) || registration == null || !registration.canCommit(server)) {
            return ParallelCapacity.remaining(definition, 1, 0, 0);
        }
        int hardware = ParallelCapacity.capture(registration, server).limit();
        long usedHardware = 0;
        long usedExtra = 0;
        for (var entry : runState.view().entrySet()) {
            if (!entry.getValue().runs().isEmpty()) {
                int paidBase = entry.getValue().runs().getFirst().parallelBase();
                usedHardware += Math.max(0L, (long) entry.getValue().runs().size() - paidBase);
            }
            usedExtra += Math.max(0, entry.getValue().runs().size() - 1);
        }

        return ParallelCapacity.remaining(registration.pattern.definition, hardware, usedHardware, usedExtra);
    }

    @Override
    protected boolean prepareTick(ServerLevel server) {
        if (!server.getServer().isSameThread()) {
            return false;
        }
        tickResourceTickets.beginTick(server.getGameTime());
        TickOutputWork.beginTick(
                this,
                server.getGameTime(),
                () -> runState.view().values().stream().flatMap(set -> set.runs().stream()).map(FrozenRecipeRun::runId));
        return true;
    }

    @Override
    protected void discoverMachine(ServerLevel server) {
        if (getBlockState().getBlock() instanceof FactoryControllerBlock block && persistentStateValid() && runState.view().isEmpty() && runState.startingThreads().isEmpty() && (registration == null || registration.verifier.state() == VerificationState.INVALID)) {
            var found = genericDiscovery.advance(
                    server,
                    worldPosition,
                    structureOrientation(server),
                    blueprintMachineId(),
                    block.dedicated() == null ? null : block.dedicated().machine(),
                    true);

            if (found != null && !found.equals(machineId)) {
                threadConfiguration.configureMachine(found);
            }
        } else {
            genericDiscovery.pauseCapture();
        }
    }

    @Override
    protected void advanceProduction(ServerLevel server) {
        if (!productionDeferred(server)) {
            var ticket = registration;
            execution.advance(server, signalPaused());
            energyTransfer.advance(server, ticket);
        }
    }

    @Override
    public UpgradeStartState upgradeStartState(String threadId) {
        requireUpgradeThread();
        var thread = threadConfiguration.scheduler().channel(threadId);

        return thread == null ? null : new UpgradeStartState(
                thread.threadId(),
                thread.machineId(),
                thread.enabled(),
                thread.lockedRecipe(),
                thread.upgradeSnapshot());
    }

    @Override
    public boolean upgradeRunIdle(String threadId) {
        requireUpgradeThread();

        return runSet(threadId).isEmpty();
    }

    @Override
    public List<FrozenRecipeRun> upgradeRuns(String threadId) {
        requireUpgradeThread();
        var thread = threadConfiguration.scheduler().channel(threadId);

        return thread == null || !thread.enabled() || !canCommitProduction() ? List.of() : runSet(threadId).runs();
    }

    @Override
    public UpgradeRuntimeWork upgradeRuntimeWork() {
        return runtimeUpgrades;
    }

    private boolean orientationAllowed() {
        var definition = StructureService.definition(machineId);
        return level instanceof ServerLevel server && definition != null && definition.allows(structureOrientation(server));
    }

    @Override
    public boolean structureSchemaSupported() {
        return persistentStateValid();
    }

    @Override
    public MachineOrientation structureOrientation(ServerLevel server) {
        BlockState state = server.getBlockState(worldPosition);
        if (state.hasProperty(FactoryControllerBlock.FACING) && state.hasProperty(FactoryControllerBlock.ROLL)) {
            return MachineOrientation
                    .of(state.getValue(FactoryControllerBlock.FACING), state.getValue(FactoryControllerBlock.ROLL));
        }
        return MachineOrientation.of(Direction.NORTH, 0);
    }

    @Override
    public boolean matchesStructureBlock(BlockState state) {
        return state.getBlock() instanceof FactoryControllerBlock && state.is(getBlockState().getBlock());
    }

    @Override
    public Component getDisplayName() {
        if (verificationState() == VerificationState.CONFIRMED) {
            var definition = StructureService.definition(machineId);
            if (definition != null) {
                return Component.translatable(definition.translationKey());
            }
        }
        if (getBlockState().getBlock() instanceof FactoryControllerBlock block && block.dedicated() != null) {
            return block.asItem().getName(block.asItem().getDefaultInstance());
        }
        return Component.translatable("block.mmcece.factory_controller");
    }

    @Override
    public void writeClientSideData(AbstractContainerMenu menu, RegistryFriendlyByteBuf data) {
        // NeoForge appends the opening block position after this provider data.
        ((FactoryControllerMenu) menu).writeSession(data);
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return player.isSpectator() ? null : new FactoryControllerMenu(id, inventory, this);
    }

    @Override
    protected void applyImplicitComponents(BlockEntity.DataComponentInput input) {
        super.applyImplicitComponents(input);
        // The drop payload was restored by ControllerBlockItem. Never retain a second
        // copy on the BE.
        input.get(MachineDataComponents.FACTORY_DROP.get());
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (!persistentStateValid && opaqueFactoryState != null) {
            tag.merge(opaqueFactoryState);
            return;
        }
        tag.putInt("mmcece_factory_schema", FACTORY_SCHEMA);
        tag.putBoolean("upgrade_sources_managed", upgrades.managed());
        threadConfiguration.save(tag);
        tag.putString("machine", machineId.toString());
        runState.save(tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        if (level instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Factory load");
            if (UpgradeLifecyclePublisher.isDispatchingAny() || !runState.startingThreads().isEmpty()) {
                throw new IllegalStateException("Factory load during an active upgrade callback or startup");
            }
        }
        super.loadAdditional(tag, registries);
    }

    @Override
    protected void restoreProduction(CompoundTag tag, HolderLookup.Provider registries) {
        persistentStateValid = false;
        threadConfiguration.resetState();
        opaqueFactoryState = null;
        upgrades.resetState();
        runState.clearRuns();
        runState.clearStarts();
        tickResourceTickets.clear();
        restoreFactory(tag, registries);
    }

    private void restoreFactory(CompoundTag tag, HolderLookup.Provider registries) {
        if (!tag.contains("mmcece_factory_schema", Tag.TAG_INT) || tag.getInt("mmcece_factory_schema") != FACTORY_SCHEMA || !tag.contains("upgrade_sources_managed", Tag.TAG_BYTE) || tag.getByte("upgrade_sources_managed") < 0 || tag.getByte("upgrade_sources_managed") > 1 || !FactoryThreadConfiguration.hasSavedFields(tag) || !tag.contains("machine", Tag.TAG_STRING) || !tag.contains("runs", Tag.TAG_LIST)) {
            threadConfiguration.resetState();
            preserveOpaqueFactoryState(tag);
            return;
        }
        try {
            upgrades.restoreManaged(tag.getBoolean("upgrade_sources_managed"));
            machineId = ResourceLocation.parse(tag.getString("machine"));
            threadConfiguration.load(tag);
            if (threadConfiguration.scheduler().channels().stream()
                    .anyMatch(thread -> !thread.machineId().equals(machineId))) {
                throw new IllegalArgumentException("Factory thread machine differs from its controller");
            }
            runState.load(tag, registries);
            persistentStateValid = true;
            long rejected = runState.rejectedRunCount();
            if (rejected > 0) {
                var reason = runState.view().values().stream().flatMap(set -> set.rejectedEntries().stream()).findFirst()
                        .orElseThrow().reason();
                ModularMachine.LOGGER.warn(
                        "Factory {} preserved {} rejected nested paid run entries; other valid runs remain restored. First rejection: {}",
                        worldPosition,
                        rejected,
                        reason);
            }
        } catch (RuntimeException exception) {
            threadConfiguration.resetState();
            runState.clearRuns();
            preserveOpaqueFactoryState(tag);
        }
    }

    private void preserveOpaqueFactoryState(CompoundTag tag) {
        opaqueFactoryState = new CompoundTag();
        for (String key : List.of(
                "mmcece_factory_schema",
                "upgrade_sources_managed",
                "threads_initialized",
                "configuration_revision",
                "machine",
                "scheduler_cursor",
                "scheduler_round",
                "scheduler_waiting",
                "threads",
                "runs")) {
            if (tag.contains(key)) {
                opaqueFactoryState.put(key, tag.get(key).copy());
            }
        }
    }

    /**
     * Carry paid state and command markers, never a deferred world command outbox.
     */
    public CompoundTag portableData(HolderLookup.Provider registries) {
        var root = saveWithoutMetadata(registries);
        root.put(ControllerCommandState.NBT_KEY, commandState().save(true));
        root.put(PatternRunSources.NBT_KEY, patternRunSources().save());

        return root;
    }
}
