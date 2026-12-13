package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternProviderState;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceLedger.JobStatus;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Internal recipe ownership and per-container source expansion. Cached
 * declarations contain no world authority; every use revalidates the live owner
 * and gateway.
 */
public final class PatternProductionService {
  private static final Map<StructureService.StructureSubject, OwnerState> OWNERS = new WeakHashMap<>();
  private static final Map<PatternProviderBlockEntity, ProviderCache> PROVIDERS = new WeakHashMap<>();

  private record ProviderCache(
      UUID instance,
      long revision,
      List<PatternProviderState.ContainerView> containers,
      Map<PatternDefinition, PatternRecipeDefinition> decoded) {
  }

  private static final class OwnerState {
    private WeakReference<StructureService.Registration> registration = new WeakReference<>(null);
    private long structureRevision = -1;
    private List<Gateway> gateways = List.of();
    private long rotation;
  }

  private record Gateway(BlockPos position, String selector) {
  }

  private record ProviderSelector(PatternProviderBlockEntity provider, String selector) {
  }

  private record LiveGateway(PatternProviderBlockEntity provider, BlockEntity entity, String selector) {
  }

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
    return registration != null
        && state != null
        && state.registration.get() == registration
        && state.structureRevision == registration.verifier.revision()
        && state.gateways.isEmpty();
  }

  public static List<PatternInputSource> sources(StructureService.StructureSubject owner) {
    if (!(owner.structureLevel() instanceof ServerLevel level)) {
      return List.of();
    }
    ServerThreadGuard.require(level, "Pattern source capture");
    if (!current(owner, level)) {
      return List.of();
    }
    var state = OWNERS.computeIfAbsent(owner, ignored -> new OwnerState());
    refreshGateways(owner, level, state);
    var result = new ArrayList<PatternInputSource>();
    var independent = new ArrayList<PatternInputSource>();
    var jobEligibility = new HashMap<UUID, Boolean>();
    for (var gateway : liveGateways(owner, level, state)) {
      var provider = gateway.provider();
      var providerCache = capture(provider);
      for (var container : providerCache.containers()) {
        if (container.retired() || container.resources().returnRequested()) {
          continue;
        }
        var decoded = providerCache.decoded().get(container.pattern());
        if (decoded == null) {
          continue;
        }
        if (!container.resources().unowned().isEmpty()) {
          var source = new PatternInputSource(
              provider,
              gateway.entity(),
              gateway.selector(),
              container.address(),
              null,
              null,
              container,
              decoded);
          if (source.startLimit() > 0) {
            result.add(source);
          }
        }
        for (var receipt : container.resources().receipts().entrySet()) {
          if (receipt.getValue().status() == JobStatus.ACTIVE
              && !receipt.getValue().remaining().isEmpty()
              && jobEligibility.computeIfAbsent(receipt.getKey(), id -> PatternJobs.canStart(level, id))) {
            var source = new PatternInputSource(
                provider,
                gateway.entity(),
                gateway.selector(),
                container.address(),
                receipt.getKey(),
                null,
                container,
                decoded);
            if (source.startLimit() > 0) {
              result.add(source);
            }
          }
        }
      }
      independent.add(new PatternInputSource(provider, gateway.entity(), gateway.selector(), null, null, null));
    }
    long turn = state.rotation++;
    if (!result.isEmpty()) {
      Collections.rotate(result, -(int) Math.floorMod(turn, result.size()));
    }
    if (!independent.isEmpty()) {
      Collections.rotate(independent, -(int) Math.floorMod(turn, independent.size()));
    }
    result.addAll(independent);

    return List.copyOf(result);
  }

  private static ProviderCache capture(PatternProviderBlockEntity provider) {
    var previous = PROVIDERS.get(provider);
    if (previous != null
        && previous.instance().equals(provider.instanceId())
        && previous.revision() == provider.state().revision()) {
      return previous;
    }
    var containers = provider.state().containers();
    var decoded = new HashMap<PatternDefinition, PatternRecipeDefinition>();
    for (var container : containers) {
      if (container.retired() || decoded.containsKey(container.pattern())) {
        continue;
      }
      var pattern = previous == null ? null : previous.decoded().get(container.pattern());
      if (pattern == null) {
        pattern = provider.connection().pattern(container.pattern().stack(provider.getLevel().registryAccess()))
            .orElse(null);
      }
      if (pattern != null) {
        decoded.put(container.pattern(), pattern);
      }
    }
    var result = new ProviderCache(provider.instanceId(), provider.state().revision(), containers, Map.copyOf(decoded));
    PROVIDERS.put(provider, result);

    return result;
  }

  private static boolean current(StructureService.StructureSubject owner, ServerLevel level) {
    var position = owner.structurePosition();
    var registration = owner.structureRegistration();

    return !owner.structureRemoved()
        && owner.structureSchemaSupported()
        && level.hasChunkAt(position)
        && level.getBlockEntity(position) == owner
        && registration != null
        && registration.controller == owner
        && registration.canCommit(level);
  }

  private static boolean refreshGateways(StructureService.StructureSubject owner, ServerLevel level, OwnerState state) {
    var registration = owner.structureRegistration();
    long revision = registration.verifier.revision();
    if (state.registration.get() == registration && state.structureRevision == revision) {
      return false;
    }
    var gateways = new ArrayList<Gateway>();
    for (int index = 0; index < registration.pattern.definition.parts().size(); index++) {
      var position = registration.pattern.position(index);
      if (position.equals(owner.structurePosition()) || !level.hasChunkAt(position)) {
        continue;
      }
      var entity = level.getBlockEntity(position);
      if (entity instanceof PatternProviderBlockEntity || entity instanceof PatternMirrorBlockEntity) {
        gateways.add(new Gateway(position, registration.pattern.definition.parts().get(index).selector()));
      }
    }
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
      if (!level.hasChunkAt(gateway.position())) {
        continue;
      }
      var entity = level.getBlockEntity(gateway.position());
      var provider = entity instanceof PatternProviderBlockEntity direct ? direct : entity instanceof PatternMirrorBlockEntity mirror ? mirror
          .resolveProvider().orElse(null) : null;
      if (provider != null && provider.getLevel() == level && provider.canMutate()) {
        unique.putIfAbsent(
            new ProviderSelector(provider, gateway.selector()),
            new LiveGateway(provider, entity, gateway.selector()));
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
      if (thread == null
          || !thread.enabled()
          || factory.scheduler().channels().indexOf(thread) >= factory.maximumBusinessThreads()
          || !factory.upgradeRestrictionsCurrent()) {
        return null;
      }
      return thread.upgradeSnapshot();
    }

    return null;
  }

  public static void invalidateProvider(PatternProviderBlockEntity provider) {
    PROVIDERS.remove(provider);
  }

  public static void stopped() {
    OWNERS.clear();
    PROVIDERS.clear();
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
        .terminal(PatternCompatibilityProof.Status.NO_MATCH) : PatternRecipeChecks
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
    boolean fixed = recipe.inputs().stream().anyMatch(ItemAmount::parallelUnaffected)
        || recipe.outputs().stream().anyMatch(ItemAmount::parallelUnaffected)
        || recipe.fluidInputRequirements().stream().anyMatch(value -> value.parallelUnaffected())
        || recipe.fluidOutputRequirements().stream().anyMatch(value -> value.parallelUnaffected());

    return fixed ? Math.min(limit, 1) : limit;
  }

  /**
   * Content changes wake only controllers that currently reference this physical
   * host.
   */
  public static void resourcesChanged(PatternProviderBlockEntity provider) {
    if (!(provider.getLevel() instanceof ServerLevel level)) {
      return;
    }
    ServerThreadGuard.require(level, "Pattern resource wakeup");
    for (var entry : OWNERS.entrySet()) {
      var owner = entry.getKey();
      if (owner.structureLevel() == level
          && current(owner, level)
          && liveGateways(owner, level, entry.getValue()).stream()
              .anyMatch(gateway -> gateway.provider() == provider)) {
        if (owner instanceof MachineControllerBlockEntity ordinary) {
          ordinary.patternResourcesChanged();
        } else if (owner instanceof FactoryControllerBlockEntity factory) {
          factory.patternResourcesChanged();
        }
      }
    }
  }

  private PatternProductionService() {
  }
}
