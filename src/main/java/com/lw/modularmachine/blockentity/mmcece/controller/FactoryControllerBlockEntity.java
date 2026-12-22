package com.lw.modularmachine.blockentity.mmcece.controller;

import com.lw.modularmachine.machine.component.ResourcePortHost;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.FactoryRunResourceResult;
import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.factory.FactoryExecutionCoordinator;
import com.lw.modularmachine.machine.factory.FactoryUpgradeSources;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.appearance.MachineComponentType;
import com.lw.modularmachine.machine.controller.GenericControllerDiscovery;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.script.ControllerVisualData;
import com.lw.modularmachine.machine.controller.script.ControllerVisualDataSync;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipState;
import com.lw.modularmachine.machine.recipe.command.ControllerCommandState;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipService;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunState;
import com.lw.modularmachine.machine.factory.run.FactoryRunCoordinator;
import com.lw.modularmachine.machine.factory.thread.FactoryScheduler;
import com.lw.modularmachine.machine.factory.FactorySearchCoordinator;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions.Result;
import com.lw.modularmachine.machine.upgrade.UpgradeRuntimeWork;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;
import com.lw.modularmachine.machine.upgrade.UpgradeStartState;
import com.lw.modularmachine.machine.orientation.ControllerPlacementData;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.recipe.execution.FactoryOutputEngine;
import com.lw.modularmachine.machine.recipe.execution.FactoryParallelResourceCommitter;
import com.lw.modularmachine.machine.recipe.execution.FactoryParallelStarter;
import com.lw.modularmachine.machine.recipe.execution.FactoryRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.FactoryRunResourceCommitter;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.CompletionOutputWork;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.execution.PatternRunSources;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.controller.MachineEventPublisher;
import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.smart.SmartInterfaceEventPublisher;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.machine.controller.ControllerBlueprintInventory;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import com.lw.modularmachine.blockentity.ServerTicking;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.recipe.execution.RecipeTickPreparation;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import java.util.HashSet;

public final class FactoryControllerBlockEntity extends BlockEntity implements MenuProvider, ControllerServices.Host, ServerTicking {
  private static final int FACTORY_SCHEMA = 7;
  private final ControllerMetrics metrics = new ControllerMetrics();
  private final RecipeExecutionTicket.TickCache tickResourceTickets = new RecipeExecutionTicket.TickCache();

  public RecipeExecutionTicket.TickCache tickResourceTickets() {
    return tickResourceTickets;
  }

  private final FactoryThreadConfiguration threadConfiguration = new FactoryThreadConfiguration(
      new ThreadConfigurationHost());
  private boolean persistentStateValid = true;
  private CompoundTag opaqueFactoryState;
  private ControllerScriptState controllerScriptState = ControllerScriptState.empty();
  private ControllerVisualData clientVisualData;
  private Tag unsupportedScriptData;
  private ControllerOwnershipState ownership = ControllerOwnershipState.empty();
  private ControllerCommandState commandState = new ControllerCommandState();
  private PatternRunSources patternRunSources = new PatternRunSources();
  private final GenericControllerDiscovery genericDiscovery = new GenericControllerDiscovery();
  private ResourceLocation machineId = ControllerPlacementData.UNBOUND_MACHINE;
  private final ControllerBlueprintInventory blueprintInventory = new ControllerBlueprintInventory(
      this::checkBlueprintWrite,
      this::blueprintChanged);
  private StructureService.Registration registration;
  private VerificationState detachedState = VerificationState.PENDING;
  private VerificationFailure detachedFailure = VerificationFailure.UNVERIFIED;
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

  private final ControllerServices services = new ControllerServices(this, this::prepareMachineLoad);
  private final MachineComponentManager components = new MachineComponentManager(
      services,
      genericDiscovery,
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
      return verificationState() == VerificationState.CONFIRMED;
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
      return canCommitStructure()
          && run.matchesBindings(registration)
          && PatternRunSources.available(FactoryControllerBlockEntity.this, run);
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
        if (UpgradeLifecyclePublisher.isDispatchingAny()
            || SmartInterfaceEventPublisher.isDispatching()
            || !runState.startingThreads().isEmpty()) {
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
      return verificationState() == VerificationState.CONFIRMED && upgrades.valid();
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
    public RecipeSearch beginSearch(String threadId, RecipeCatalog catalog, Set<String> allowed, RecipeSearch.LockedRestart restart) {
      return RecipeSearch.beginFactory(FactoryControllerBlockEntity.this, threadId, catalog, allowed, restart)
          .orElse(null);
    }
    @Override
    public RecipeSearch beginSearch(String threadId, RecipeCatalog catalog, Set<String> allowed, RecipeSearch.LockedRestart restart, RecipeSearch.IndexContinuation continuation) {
      return RecipeSearch
          .beginFactory(FactoryControllerBlockEntity.this, threadId, catalog, allowed, restart, continuation)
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
      return !structureRemoved()
          && level.hasChunkAt(worldPosition)
          && level.getBlockEntity(worldPosition) == FactoryControllerBlockEntity.this;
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
      return !(getBlockState().getBlock() instanceof FactoryControllerBlock block)
          || block.dedicated() == null
          || block.dedicated().machine().equals(machine)
          || Objects.equals(machine, blueprintInventory.machine());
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
    public boolean recipeBelongsTo(ResourceLocation machine, ResourceLocation recipe) {
      return MachineRecipeService.recipeBelongsTo(((ServerLevel) level).getServer(), machine, recipe).orElse(false);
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

  private void blueprintChanged() {
    PatternProductionService.invalidate(this);
    setChanged();
    if (level instanceof ServerLevel) {
      boolean formed = registration != null && registration.verifier.state() == VerificationState.CONFIRMED;
      genericDiscovery.clear();
      searchCoordinator.invalidate();
      var target = blueprintInventory.machine();
      if (!formed
          && target != null
          && !target.equals(machineId)
          && threadConfiguration.configureMachine(target) == ConfigurationResult.SUCCESS) {
        return;
      }
      StructureService.selectionChanged(this);
    }
  }

  public FactoryControllerBlockEntity(BlockPos pos, BlockState state) {
    super(MachineRegistries.FACTORY_CONTROLLER_ENTITY.get(), pos, state);
    if (state.getBlock() instanceof FactoryControllerBlock block && block.dedicated() != null) {
      machineId = block.dedicated().machine();
    }

  }

  @Override
  public ControllerOwnershipState ownershipState() {
    return ownership;
  }

  public PatternRunSources patternRunSources() {
    return patternRunSources;
  }

  public void patternResourcesChanged() {
    if (components.loaded() && level instanceof ServerLevel server) {
      if (!server.getServer().isSameThread()) {
        throw new IllegalStateException("Pattern resource notification outside server thread");
      }
      // Wake idle retries; in-flight searches retain their bounded progress and
      // invalidate themselves only when their actual dependencies change.
      wakeRecipeSearch();
      setChanged();
    }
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
  public void wakeRecipeSearch(ResourcePortHost port) {
    if (components.loaded()) {
      searchCoordinator.wakeRetries(port);
      if (!port.resources().kind().isInput()) {
        runCoordinator.wakeOutputs();
      }
    }
  }

  @Override
  public ControllerCommandState commandState() {
    return commandState;
  }

  @Override
  public boolean commandExecutionAllowed() {
    return commandState.valid()
        && persistentStateValid()
        && runState.startingThreads().isEmpty()
        && !UpgradeLifecyclePublisher.isDispatchingAny()
        && !SmartInterfaceEventPublisher.isDispatching();
  }

  @Override
  public void initializePlayerOwner(UUID playerId) {
    ControllerOwnershipService.requireInitialization(this);
    checkBlueprintWrite();
    var claimed = ownership.claimIfUnowned(playerId);
    if (claimed != ownership) {
      ownership = claimed;
      setChanged();
      ControllerOwnershipService.synchronize(this);
    }

  }

  @Override
  public void onLoad() {
    super.onLoad();
    if (!(level instanceof ServerLevel) || components.loaded() || isRemoved()) {
      return;
    }
    components.load();
    refreshAppearanceState();
  }

  private void prepareMachineLoad() {
    if (blueprintInventory.machine() != null && !blueprintInventory.machine().equals(machineId)) {
      threadConfiguration.configureMachine(blueprintInventory.machine());
    }
  }

  @Override
  public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
    return ControllerVisualData.save(ownership.clientTag(), this);
  }

  @Override
  public ClientboundBlockEntityDataPacket getUpdatePacket() {
    return ClientboundBlockEntityDataPacket.create(this);
  }

  @Override
  public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
    if (level != null && level.isClientSide) {
      ownership = ControllerOwnershipState.load(tag);
      ControllerVisualData.applyClientTag(this, tag, clientVisualData, machineId, (visual, machine) -> {
        clientVisualData = visual;
        machineId = machine;
      });
    }

  }

  @Override
  public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet, HolderLookup.Provider registries) {
    handleUpdateTag(packet.getTag(), registries);
  }

  @Override
  public void setRemoved() {
    detachRuntime();
    super.setRemoved();
  }

  @Override
  public void onChunkUnloaded() {
    detachRuntime();
    super.onChunkUnloaded();
  }

  @Override
  public void retireMachine() {
    detachRuntime();
  }

  @Override
  public void destroyMachine() {
    services.retire(components, true);
  }

  private void detachRuntime() {
    clientVisualData = null;
    services.retire(components, false);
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
    if (runSet(threadId).hasRejectedEntries()) {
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

    return preset
        .startAllowed(threadId, threadConfiguration.scheduler().channels(), occupied, maximumBusinessThreads());
  }

  /** Internal start admission; existing paid runs keep their admitted thread. */
  public boolean recipeThreadAllowed(String threadId, ResourceLocation recipeId, RecipeExecutionOptions options) {
    requireUpgradeThread();
    var thread = threadId == null ? null : threadConfiguration.scheduler().channel(threadId);
    if (threadId == null
        || recipeId == null
        || options == null
        || thread == null
        || !thread.enabled()
        || !options.accepts(threadId)
        || !FactoryThreadPreset.accepts(machineId, threadId, recipeId)
        || thread.lockedRecipe() != null && !thread.lockedRecipe().equals(recipeId)) {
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

  public String recipeInterfaceFailure(String threadId) {
    return run(threadId).isEmpty() ? searchCoordinator.interfaceFailure(threadId) : "";
  }

  public boolean persistentStateValid() {
    return persistentStateValid && unsupportedScriptData == null && blueprintInventory.valid();
  }

  @Override
  public ControllerScriptState scriptState() {
    if (level instanceof ServerLevel server) {
      ServerThreadGuard.require(server, "Factory controller script state read");
    }

    return controllerScriptState;
  }

  @Override
  public boolean scriptStateAvailable() {
    return persistentStateValid();
  }

  @Override
  public boolean scriptStateEditingAllowed() {
    if (!(level instanceof ServerLevel server)) {
      return false;
    }
    ServerThreadGuard.require(server, "Factory controller script state edited");

    return persistentStateValid()
        && !structureRemoved()
        && server.hasChunkAt(worldPosition)
        && server.getBlockEntity(worldPosition) == this
        && matchesStructureBlock(server.getBlockState(worldPosition))
        && runState.startingThreads().isEmpty()
        && !UpgradeLifecyclePublisher.isDispatchingAny()
        && !RecipeLifecyclePublisher.isDispatching()
        && !SmartInterfaceEventPublisher.isDispatching();
  }

  @Override
  public boolean replaceControllerScriptState(ControllerScriptState expected, ControllerScriptState replacement) {
    Objects.requireNonNull(expected, "expected");
    Objects.requireNonNull(replacement, "replacement");
    if (!scriptStateEditingAllowed()
        || controllerScriptState != expected
        || expected.revision() == Long.MAX_VALUE
        || replacement.revision() != expected.revision() + 1) {
      return false;
    }
    PatternProductionService.invalidate(this);
    services.appearanceChanged();
    controllerScriptState = replacement;
    if (!expected.snapshot().customData().equals(replacement.snapshot().customData())) {
      ControllerVisualDataSync.schedule(this);
    }
    searchCoordinator.invalidate();
    MachineRecipeService.invalidateControllerScriptData(this);
    setChanged();

    return true;
  }

  @Override
  public boolean clearControllerScriptState() {
    if (!scriptStateEditingAllowed()) {
      return false;
    }
    var previous = controllerScriptState;
    if (previous.isEmpty()) {
      return true;
    }

    return replaceControllerScriptState(previous, previous.cleared());
  }

  /** Client presentation data, independent from saved server script state. */
  public String clientCustomData() {
    return clientVisualData == null ? "{}" : clientVisualData.customData();
  }

  public ControllerBlueprintInventory blueprintInventory() {
    return blueprintInventory;
  }

  private void checkBlueprintWrite() {
    if (level instanceof ServerLevel server) {
      ServerThreadGuard.require(server, "Factory blueprint edit");
      if (!runState.startingThreads().isEmpty()
          || UpgradeLifecyclePublisher.isDispatchingAny()
          || RecipeLifecyclePublisher.isDispatching()
          || SmartInterfaceEventPublisher.isDispatching(this)) {
        throw new IllegalStateException("Factory blueprint edit during an active transaction or callback");
      }
    }
  }

  @Override
  public boolean allowsStructureDefinition(MachineDefinition definition) {
    return !definition.requiresBlueprint() || definition.id().equals(blueprintInventory.machine());
  }

  public ControllerMetrics.Snapshot performance() {
    return metrics.snapshot(level);
  }

  public ResourceLocation machineId() {
    return machineId;
  }

  public VerificationState verificationState() {
    if (registration != null) {
      return registration.verifier.state();
    }
    return persistentStateValid
        && StructureService.definition(machineId) != null
        && orientationAllowed() ? detachedState : VerificationState.INVALID;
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
    return level instanceof ServerLevel server
        && patternRunSources.valid()
        && registration != null
        && registration.canCommit(server);
  }

  public StructureService.Registration registration() {
    return registration;
  }

  @Override
  public StructureService.Registration structureRegistration() {
    return registration;
  }

  public void bindMachine(ResourceLocation id) {
    if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) {
      throw new IllegalStateException("Binding outside server thread");
    }
    if (getBlockState().getBlock() instanceof FactoryControllerBlock block
        && block.dedicated() != null
        && !block.dedicated().machine().equals(id)
        && !id.equals(blueprintInventory.machine())) {
      throw new IllegalArgumentException("Dedicated factory needs a blueprint to select another machine");
    }
    if (id == null || !persistentStateValid) {
      throw new IllegalArgumentException("Invalid factory machine binding");
    }
    if (UpgradeLifecyclePublisher.isDispatchingAny()
        || !runState.startingThreads().isEmpty()
        || !runState.view().isEmpty() && !id.equals(machineId)) {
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
  public void attach(StructureService.Registration registration) {
    components.invalidateContext();
    tickResourceTickets.clear();
    this.registration = registration;
    detachedState = VerificationState.PENDING;
    detachedFailure = VerificationFailure.UNVERIFIED;
    refreshAppearanceState();
  }

  @Override
  public void failPreparation(VerificationFailure failure) {
    attach(null);
    detachedState = VerificationState.INVALID;
    detachedFailure = failure;
    refreshAppearanceState();
  }

  public void refreshAppearanceState() {
    if (!(level instanceof ServerLevel server) || !(getBlockState().getBlock() instanceof FactoryControllerBlock)) {
      return;
    }
    ServerThreadGuard.require(server, "Factory appearance refreshed");
    if (structureRemoved() || !server.hasChunkAt(worldPosition) || server.getBlockEntity(worldPosition) != this) {
      return;
    }
    var definition = StructureService.definition(machineId);
    var verification = verificationState();
    boolean formed = verification == VerificationState.CONFIRMED && definition != null;
    boolean hidden = formed && definition.hidesComponent(MachineComponentType.CONTROLLER);
    var appearance = ControllerAppearance
        .factory(verification, threadConfiguration.scheduler().channels(), runState.view(), upgrades.valid());
    ControllerAppearance.sync(this, formed, hidden, appearance);
  }

  @Override
  public boolean revalidateStructure(StructureService.Registration registration) {
    return level instanceof ServerLevel server
        && this.registration == registration
        && registration != null
        && registration.canCommit(server)
        && registration.revalidateModifiers(server);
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
    var definition = StructureService.definition(machineId);
    if (definition != null && !definition.parallelizable()) {
      return 1;
    }
    if (!(level instanceof ServerLevel server) || registration == null || !registration.canCommit(server)) {
      return thread.upgradeSnapshot().parallelLimit();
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
    long available = Math.max(0L, hardware - 1L - usedHardware);
    long requested = Math.min(Integer.MAX_VALUE, thread.upgradeSnapshot().parallelLimit() + available);
    long global = Math.max(1L, registration.pattern.definition.maxParallelism() - usedExtra);

    return (int) Math.max(1, Math.min(requested, global));
  }

  @Override
  public void serverTick() {
    if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) {
      return;
    }
    tickResourceTickets.beginTick(server.getGameTime());
    TickOutputWork.beginTick(
        this,
        server.getGameTime(),
        () -> runState.view().values().stream().flatMap(set -> set.runs().stream()).map(FrozenRecipeRun::runId));

    if (UpgradeLifecyclePublisher.isDispatchingAny()
        || RecipeLifecyclePublisher.isDispatching()
        || SmartInterfaceEventPublisher.isDispatching()
        || !runState.startingThreads().isEmpty()) {
      return;
    }
    if (!services.beginTick(components, server)) {
      return;
    }
    try {
      MachineEventPublisher.tick(this, MachineEvents.Type.MACHINE_PRE_TICK);
      if (components.loaded()) {
        tickController(server);
      }
    } finally {
      services.finishTick(server.getGameTime());
      RecipeLifecyclePublisher.machineTick(this);
      MachineEventPublisher.tick(this, MachineEvents.Type.MACHINE_POST_TICK);
      MachineEventPublisher.tick(this, MachineEvents.Type.MACHINE_TICK);
    }
  }

  private void tickController(ServerLevel server) {
    if (getBlockState().getBlock() instanceof FactoryControllerBlock block
        && persistentStateValid()
        && runState.view().isEmpty()
        && runState.startingThreads().isEmpty()
        && (registration == null || registration.verifier.state() == VerificationState.INVALID)) {
      var found = genericDiscovery.advance(
          server,
          worldPosition,
          structureOrientation(server),
          blueprintInventory.machine(),
          block.dedicated() == null ? null : block.dedicated().machine(),
          true);

      if (found != null && !found.equals(machineId)) {
        threadConfiguration.configureMachine(found);
      }
    }

    StructureService.register(this);
    services.observeStructure(components, server);
    if (!commandExecutionAllowed() || !commandState.deferProduction(server.getGameTime())) {
      execution.advance(server);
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

    return thread == null || !thread.enabled() ? List.of() : runSet(threadId).runs();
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
  public BlockPos structurePosition() {
    return worldPosition;
  }

  @Override
  public Level structureLevel() {
    return level;
  }

  @Override
  public ResourceLocation structureMachineId() {
    return machineId;
  }

  @Override
  public boolean structureSchemaSupported() {
    return persistentStateValid();
  }

  @Override
  public boolean structureRemoved() {
    return isRemoved() || services.retired();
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
    ownership.save(tag);
    tag.put(ControllerCommandState.NBT_KEY, commandState.save(false));
    tag.put(PatternRunSources.NBT_KEY, patternRunSources.save());
    tag.put("controller_blueprint", blueprintInventory.save(registries));
    tag.put(
        ControllerScriptState.NBT_KEY,
        unsupportedScriptData == null ? controllerScriptState.save() : unsupportedScriptData.copy());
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
      if (UpgradeLifecyclePublisher.isDispatchingAny()
          || SmartInterfaceEventPublisher.isDispatching()
          || !runState.startingThreads().isEmpty()) {
        throw new IllegalStateException("Factory load during an active upgrade callback or startup");
      }
    }
    components.invalidateContext();
    super.loadAdditional(tag, registries);
    ownership = ControllerOwnershipState.load(tag);
    commandState = ControllerCommandState.load(tag.get(ControllerCommandState.NBT_KEY));
    patternRunSources = PatternRunSources.load(tag.get(PatternRunSources.NBT_KEY));
    controllerScriptState = ControllerScriptState.empty();
    unsupportedScriptData = null;
    try {
      controllerScriptState = ControllerScriptState.load(tag.get(ControllerScriptState.NBT_KEY));
    } catch (RuntimeException invalidScriptData) {
      unsupportedScriptData = tag.get(ControllerScriptState.NBT_KEY).copy();
    }
    genericDiscovery.clear();
    blueprintInventory.load(registries, tag.get("controller_blueprint"));
    persistentStateValid = false;
    threadConfiguration.resetState();
    opaqueFactoryState = null;
    upgrades.resetState();
    runState.clearRuns();
    runState.clearStarts();
    tickResourceTickets.clear();
    restoreFactory(tag, registries);
    components.restored();
  }

  private void restoreFactory(CompoundTag tag, HolderLookup.Provider registries) {
    if (!tag.contains("mmcece_factory_schema", Tag.TAG_INT)
        || tag.getInt("mmcece_factory_schema") != FACTORY_SCHEMA
        || !tag.contains("upgrade_sources_managed", Tag.TAG_BYTE)
        || tag.getByte("upgrade_sources_managed") < 0
        || tag.getByte("upgrade_sources_managed") > 1
        || !FactoryThreadConfiguration.hasSavedFields(tag)
        || !tag.contains("machine", Tag.TAG_STRING)
        || !tag.contains("runs", Tag.TAG_LIST)) {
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
    root.put(ControllerCommandState.NBT_KEY, commandState.save(true));
    root.put(PatternRunSources.NBT_KEY, patternRunSources.save());

    return root;
  }
}
