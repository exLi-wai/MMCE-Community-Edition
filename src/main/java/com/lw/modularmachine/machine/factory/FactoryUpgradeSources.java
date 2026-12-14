package com.lw.modularmachine.machine.factory;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.UpgradeBusBlock;
import com.lw.modularmachine.blockentity.UpgradeBusBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.factory.thread.FactoryScheduler;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;
import com.lw.modularmachine.machine.upgrade.UpgradeBusSources;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalog;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions.Result;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Factory source discovery, restriction proofs and idle-thread snapshot
 * publication.
 */
public final class FactoryUpgradeSources implements MachineComponent {
  public interface Host {
    boolean persistentStateValid();
    boolean confirmed();
    boolean idle(String threadId);
    long occupancyRevision();
    void markChanged();
    void invalidateSearch();
    void invalidateSearch(String threadId, long tick);
  }

  private final UpgradeBusOwner owner;
  private final FactoryThreadConfiguration configuration;
  private final Host host;
  private final UpgradeBusSources installed;
  private final Map<BlockPos, UpgradeBusBlockEntity> upgradeBusSources = new HashMap<>();
  private UpgradeSnapshot pendingUpgradeSnapshot;
  private FactoryScheduler diagnosedScheduler;
  private long diagnosedOccupancy = -1;
  private long waitingOccupancy = -1;
  private long upgradeSourceEpoch;
  private boolean upgradeSourcesManaged;
  private boolean upgradeSourcesValid;
  private Result upgradeRestrictionStatus = UpgradeRestrictions.evaluate(List.of());

  public FactoryUpgradeSources(UpgradeBusOwner owner, FactoryThreadConfiguration configuration, Host host) {
    this.owner = owner;
    this.configuration = configuration;
    this.host = host;
    installed = new UpgradeBusSources(owner);
  }

  @Override
  public void onContextInvalidated() {
    clearDiscovery();
  }

  @Override
  public void onStructurePending() {
    installed.requestDiscovery();
    sourceChanged();
  }

  @Override
  public void onStructureFormed() {
    installed.requestDiscovery();
  }

  @Override
  public void onStructureInvalidated() {
    clearDiscovery();
  }

  @Override
  public void onMachineUnload() {
    clearDiscovery();
  }

  public boolean valid() {
    return upgradeSourcesValid && installed.cached();
  }

  public boolean appliedTo(FactoryThreadState thread) {
    return valid()
        && (pendingUpgradeSnapshot == null || thread.upgradeSnapshot().equals(pendingUpgradeSnapshot))
        && upgradeRestrictionsCurrent();
  }

  public boolean managed() {
    return upgradeSourcesManaged;
  }

  public void restoreManaged(boolean managed) {
    upgradeSourcesManaged = managed;
  }

  public void clearPublished() {
    installed.changed();
    pendingUpgradeSnapshot = null;
    waitingOccupancy = -1;
    diagnosedScheduler = null;
    upgradeSourcesValid = false;
  }

  public void configurationInstalled() {
    clearPublished();
  }

  public void clearBuses() {
    upgradeBusSources.clear();
    clearPublished();
  }

  /** Called while reading the factory NBT, after context invalidation. */
  public void resetState() {
    upgradeSourceEpoch = 0;
    upgradeSourcesManaged = false;
  }

  public boolean updateUpgradeSnapshot(String threadId, long expectedRevision, UpgradeSnapshot snapshot) {
    if (!(owner.getLevel() instanceof ServerLevel server) || !server.getServer().isSameThread()) {
      throw new IllegalStateException("Factory upgrade snapshot updated outside server thread");
    }
    if (!host.persistentStateValid()
        || threadId == null
        || snapshot == null
        || expectedRevision < 0
        || !host.idle(threadId)) {
      return false;
    }
    var current = configuration.scheduler().channel(threadId);
    if (current == null || current.revision() != expectedRevision) {
      return false;
    }
    final FactoryThreadState next;
    try {
      next = current.withUpgradeSnapshot(snapshot);
    } catch (IllegalArgumentException invalid) {
      return false;
    }
    if (next == current) {
      return true;
    }
    configuration.replaceRuntime(configuration.scheduler().replace(next));
    PatternProductionService.invalidate(owner);
    host.invalidateSearch(threadId, server.getGameTime());
    host.markChanged();
    return true;
  }

  public boolean updateUpgradeCatalog(String threadId, long expectedRevision, List<UpgradeEntry> entries, long revision) {
    if (entries == null || revision < 0) {
      return false;
    }
    try {
      var catalog = UpgradeCatalog.compile(entries, revision);
      return updateUpgradeSnapshot(threadId, expectedRevision, catalog.snapshot());
    } catch (IllegalArgumentException | ArithmeticException invalid) {
      return false;
    }
  }

  /**
   * Validated server-side sources used to publish immutable thread snapshots.
   */
  public record Source(BlockPos position, UpgradeCatalog catalog) {
    public Source {
      position = position.immutable();
      Objects.requireNonNull(catalog, "catalog");
    }
  }

  /**
   * Live callback sources only. A transient busy lease must not remove a binding.
   */
  public List<Source> sources() {
    requireUpgradeThread();

    return upgradeBusSources.entrySet().stream()
        .filter(entry -> entry.getValue().publishedTo(owner) && entry.getValue().isBoundTo(owner))
        .sorted(Comparator.comparingLong(entry -> entry.getKey().asLong()))
        .map(entry -> new Source(entry.getKey(), entry.getValue().upgradeCatalog(owner))).toList();
  }

  public boolean publishUpgradeBus(UpgradeBusBlockEntity bus) {
    requireUpgradeThread();
    if (!bus.isBoundTo(owner)) {
      return false;
    }
    var position = bus.getBlockPos().immutable();
    if (!upgradeBusSources.containsKey(position) && upgradeBusSources.size() >= UpgradeCatalog.MAX_SLOTS) {
      return false;
    }
    if (upgradeBusSources.put(position, bus) != bus || !bus.publishedTo(owner)) {
      sourceChanged();
    }

    return true;
  }

  public void withdrawUpgradeBus(UpgradeBusBlockEntity bus) {
    requireUpgradeThread();
    var position = bus.getBlockPos();
    var previous = upgradeBusSources.get(position);
    // Invalid contexts can carry restriction diagnostics without a published
    // catalog. A retiring instance cannot withdraw its replacement.
    if (previous == null || upgradeBusSources.remove(position, bus)) {
      sourceChanged();
    }
  }

  private void sourceChanged() {
    boolean wasValid = upgradeSourcesValid;
    clearPublished();
    if (wasValid) {
      PatternProductionService.invalidate(owner);
    }
  }

  private ServerLevel requireUpgradeThread() {
    if (!(owner.getLevel() instanceof ServerLevel server)) {
      throw new IllegalStateException("Factory upgrade sources require a server level");
    }
    ServerThreadGuard.require(server, "Factory upgrade sources accessed");

    return server;
  }

  public void clearDiscovery() {
    installed.clear();
    clearBuses();
    upgradeRestrictionStatus = UpgradeRestrictions.evaluate(List.of());
  }

  public void refreshBindings(ServerLevel server) {
    if (!installed.refreshBindings(server) && !UpgradeLifecyclePublisher.isDispatching(owner)) {
      if (upgradeSourcesValid || pendingUpgradeSnapshot != null) {
        sourceChanged();
      }
    }
  }

  public boolean containsUpgradeBusPart(BlockPos position) {
    requireUpgradeThread();

    return owner.canCommitStructure() && installed.parts().membership().contains(position);
  }

  public List<BlockPos> upgradeBusPositions() {
    var server = requireUpgradeThread();
    var registration = owner.structureRegistration();
    if (registration == null || !registration.currentForObservation(server)) {
      return List.of();
    }

    return installed.parts().positions();
  }

  public boolean mayHaveTickWork() {
    if (!UpgradeCatalogService.snapshot().hasTickWork()) {
      return false;
    }
    var level = (ServerLevel) owner.getLevel();
    for (var position : upgradeBusPositions()) {
      if (!level.hasChunkAt(position)) {
        return true;
      }
      if (!(level.getBlockState(position).getBlock() instanceof UpgradeBusBlock)) {
        continue;
      }
      if (!(level.getBlockEntity(position) instanceof UpgradeBusBlockEntity bus) || !bus.tickCostsReady(owner)) {
        return true;
      }
      if (!bus.tickCostSlots(owner).isEmpty() || !bus.tickDataSubscriptions(owner).isEmpty()) {
        return true;
      }
      if (MachineConfig.CONSERVATIVE_COMMIT_CHECK.get()) {
        try {
          if (!bus.auditTickCosts(owner)
              || !bus.tickCostSlots(owner).isEmpty()
              || !bus.tickDataSubscriptions(owner).isEmpty()) {
            return true;
          }
        } catch (RuntimeException unavailable) {
          // The regular cost preparer diagnoses a stale source and holds the paid batch.
          return true;
        }
      }
    }
    return false;
  }

  public List<UpgradeBusBlockEntity> upgradeCallbackBuses() {
    return installed.boundBuses(requireUpgradeThread());
  }

  public void refreshSnapshot() {
    if (!host.confirmed()
        || configuration.scheduler().channels().isEmpty()
        || UpgradeLifecyclePublisher.isDispatching(owner)) {
      return;
    }
    if (!installed.cached()) {
      // beginRunStart can reach this entry before the regular factory visit.
      var server = requireUpgradeThread();
      if (!installed.refreshBindings(server)) {
        return;
      }
      refreshStaticSources(server);
    }
    if (!upgradeSourcesValid) {
      diagnoseIdleThreads();
    } else if (pendingUpgradeSnapshot != null) {
      publishIdleThreads();
    }
  }

  private void refreshStaticSources(ServerLevel server) {
    clearPublished();
    var result = installed.evaluate(server);
    upgradeRestrictionStatus = result.restrictions();
    if (result.effects() != null && !result.hasBus() && !upgradeSourcesManaged) {
      // Never managed by physical buses: preserve configured thread effects.
      upgradeSourcesValid = true;
      PatternProductionService.invalidate(owner);
      owner.wakeRecipeSearch();
      return;
    }
    if (result.hasBus()) {
      upgradeSourcesManaged = true;
    }
    if (result.effects() != null) {
      try {
        long maximumRevision = configuration.scheduler().channels().stream()
            .mapToLong(FactoryThreadState::upgradeRevision).max().orElse(0L);
        long nextEpoch = Math.incrementExact(Math.max(upgradeSourceEpoch, maximumRevision));
        pendingUpgradeSnapshot = result.effects().withRevision(nextEpoch);
        upgradeSourceEpoch = nextEpoch;
        upgradeSourcesValid = true;
      } catch (IllegalArgumentException | ArithmeticException invalid) {
        upgradeSourcesValid = false;
      }
    }
    if (!upgradeSourcesValid) {
      host.invalidateSearch();
    }
    host.markChanged();
    PatternProductionService.invalidate(owner);
  }

  private void diagnoseIdleThreads() {
    var scheduler = configuration.scheduler();
    long occupancy = host.occupancyRevision();
    if (scheduler == diagnosedScheduler && diagnosedOccupancy == occupancy) {
      return;
    }
    var reason = upgradeRestrictionStatus
        .valid() ? FactoryThreadState.Reason.CHECK_ERROR : FactoryThreadState.Reason.UPGRADE_CONFLICT;
    for (var thread : scheduler.channels()) {
      if (host.idle(thread.threadId())) {
        configuration.updateThreadState(thread.threadId(), FactoryThreadState.State.WAITING, reason);
      }
    }
    diagnosedScheduler = configuration.scheduler();
    diagnosedOccupancy = occupancy;
  }

  private void publishIdleThreads() {
    long occupancy = host.occupancyRevision();
    if (occupancy >= 0 && waitingOccupancy == occupancy) {
      return;
    }
    var target = pendingUpgradeSnapshot;
    boolean complete = true;
    boolean retry = false;
    for (var thread : configuration.scheduler().channels()) {
      if (thread.upgradeSnapshot().equals(target)) {
        continue;
      }
      if (!host.idle(thread.threadId())) {
        complete = false;
        continue;
      }
      if (!updateUpgradeSnapshot(thread.threadId(), thread.revision(), target)) {
        complete = false;
        retry = true;
      }
      if (target != pendingUpgradeSnapshot || !valid()) {
        return;
      }
    }
    // Only a busy thread can wait for occupancy. A rejected write needs a retry.
    waitingOccupancy = complete || retry ? -1 : occupancy;
    if (complete) {
      pendingUpgradeSnapshot = null;
    }
  }

  public Result upgradeRestrictionStatus() {
    requireUpgradeThread();

    return upgradeRestrictionStatus;
  }

  /** Passive final fence: this read never runs a dynamic upgrade callback. */
  public boolean upgradeRestrictionsCurrent() {
    var server = requireUpgradeThread();
    if (upgradeSourcesValid) {
      return installed.current(server);
    }
    // Direct searches can precede the first BE tick. Only an unmanaged factory
    // with no candidate positions can prove absence without discovery.
    return !upgradeSourcesManaged && owner.canCommitStructure() && installed.parts().positions().isEmpty();
  }
}
