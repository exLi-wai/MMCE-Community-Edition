package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import com.lw.modularmachine.blockentity.UpgradeBusBlockEntity.StartCostLease;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData.Phase;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;
import com.lw.modularmachine.machine.upgrade.UpgradeTickCosts;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;

/** Atomic FE/t and fluid/t fee transaction for one factory run. */
public final class FactoryRunResourceCommitter {

  private FactoryRunResourceCommitter() {
  }

  public static FactoryRunResourceResult tick(FactoryControllerBlockEntity factory, String threadId, FrozenRecipeRun run) {
    if (!(factory.getLevel() instanceof ServerLevel level)
        || run.pendingOutput()
        || UpgradeLifecyclePublisher.isDispatching(factory)) {
      return FactoryRunResourceResult.STALE;
    }
    if (!factory.canCommitStructure() || !run.matchesBindings(factory.registration().pattern)) {
      return FactoryRunResourceResult.STALE;
    }
    if (run.lastProgressTick() == level.getGameTime()) {
      return FactoryRunResourceResult.STALE;
    }
    if (!PatternRunSources.available(factory, run)) {
      return FactoryRunResourceResult.STALE;
    }
    if (!CompletionOutputWork.prepare(factory, List.of(run))) {
      return FactoryRunResourceResult.RESOURCE_PLANNING;
    }
    var tickCosts = factory.upgradeRuntimeWork().prepare(threadId, List.of(run));
    if (tickCosts.status() == UpgradeTickCosts.Status.INSUFFICIENT) {
      return FactoryRunResourceResult.WAITING_UPGRADE;
    }
    if (tickCosts.status() == UpgradeTickCosts.Status.PENDING) {
      return FactoryRunResourceResult.UPGRADE_PENDING;
    }
    if (tickCosts.status() != UpgradeTickCosts.Status.READY) {
      return FactoryRunResourceResult.UPGRADE_ERROR;
    }
    var energyPlanning = EnergyTickPlanning.prepare(factory, List.of(run));
    if (energyPlanning.pending()) {
      return FactoryRunResourceResult.RESOURCE_PLANNING;
    }
    var energyOutputs = energyPlanning.outputs();
    if (energyOutputs.status() != EnergyOutputTransactions.Status.READY) {
      return switch (energyOutputs.status()) {
        case MISSING_PORT -> FactoryRunResourceResult.MISSING_ENERGY_OUTPUT;
        case BLOCKED -> FactoryRunResourceResult.OUTPUT_BLOCKED;
        default -> FactoryRunResourceResult.STALE;
      };
    }
    var beforeTick = run;
    RecipeExecutionTicket energyTicket = run.energyPerTick() > 0 ? energyPlanning.ticket() : null;
    List<EnergyDebit> energyDebits = energyPlanning.debits();
    if (run.energyPerTick() > 0) {
      switch (energyPlanning.inputStatus()) {
        case UNAVAILABLE -> {
          return FactoryRunResourceResult.WAITING_ENERGY;
        }
        case MISSING_PORT -> {
          return FactoryRunResourceResult.MISSING_ENERGY_INPUT;
        }
        case INSUFFICIENT -> {
          return applyResourceFailure(
              factory,
              threadId,
              run,
              level.getGameTime(),
              FactoryRunResourceResult.WAITING_ENERGY,
              RecipeLifecycleEvents.ResourceFailure.ENERGY,
              energyTicket);
        }
        case STALE -> {
          return FactoryRunResourceResult.STALE;
        }
        case NONE, READY -> {
        }
      }
    }
    var resourceTick = RecipeResourceExecutionRegistry.prepareTick(factory, List.of(run));
    if (resourceTick.status() == TickStatus.PENDING) {
      return FactoryRunResourceResult.RESOURCE_PLANNING;
    }
    if (resourceTick.status() == TickStatus.STALE) {
      return FactoryRunResourceResult.STALE;
    }
    if (resourceTick.status() == TickStatus.MISSING_INPUT) {
      if (resourceTick.resource() == RecipeResourceDefinitions.FLUID) {
        return FactoryRunResourceResult.MISSING_FLUID_INPUT;
      }
      return resourceTick
          .resource() == RecipeResourceDefinitions.CHEMICAL ? FactoryRunResourceResult.MISSING_CHEMICAL_INPUT : FactoryRunResourceResult.MISSING_RESOURCE_INPUT;
    }
    if (resourceTick.status() == TickStatus.MISSING_OUTPUT || resourceTick.status() == TickStatus.OUTPUT_BLOCKED) {
      return FactoryRunResourceResult.OUTPUT_BLOCKED;
    }
    if (resourceTick.status() == TickStatus.INSUFFICIENT) {
      var waiting = resourceTick
          .resource() == RecipeResourceDefinitions.CHEMICAL ? FactoryRunResourceResult.WAITING_CHEMICAL : FactoryRunResourceResult.WAITING_RESOURCE;
      if (resourceTick.resource() == RecipeResourceDefinitions.FLUID) {
        waiting = FactoryRunResourceResult.WAITING_FLUID;
      }
      return applyResourceFailure(
          factory,
          threadId,
          run,
          level.getGameTime(),
          waiting,
          RecipeLifecycleEvents.ResourceFailure.of(resourceTick.resource().resourceType()));
    }
    var additionalResources = resourceTick.prepared();
    var energyLeases = new ArrayList<MachinePortBlockEntity.EnergyStartLease>();
    var patterns = new PatternInputTransaction();
    var tickCostLeases = new ArrayList<StartCostLease>();
    var resourceTransaction = new RecipeResourceTransaction();
    resourceTransaction.phase().enlist(energyOutputs);
    var energyResources = resourceTransaction.phase();
    resourceTransaction.phase().track(tickCostLeases, StartCostLease::resolve);
    resourceTransaction.phase().enlist(additionalResources);
    resourceTransaction.phase().enlist(patterns);
    boolean committed = false;
    try {
      if (energyTicket == null
          && !additionalResources.hasWork()
          && !tickCosts.hasRuntimeWork()
          && run.energyOutputPerTick() == 0) {
        return FactoryRunResourceResult.STALE;
      }
      if (additionalResources != null) {
        additionalResources.addPatterns(patterns);
      }
      if (!tickCosts.current()
          || energyTicket == null && !factory.revalidateStructure(factory.registration())
          || !energyOutputs.current(energyTicket)
          || !additionalResources.current()
          || !tickCosts.versionsCurrent()) {
        return FactoryRunResourceResult.STALE;
      }
      patterns.acquire();
      tickCosts.acquireInto(tickCostLeases);
      if (additionalResources != null) {
        additionalResources.acquire();
      }
      for (var debit : energyDebits) {
        energyLeases.add(
            energyResources.enlist(
                debit.port().identity().acquireEnergyStart(debit.port().revision()),
                MachinePortBlockEntity.EnergyStartLease::resolve));
      }
      for (int index = 0; index < energyDebits.size(); index++) {
        var debit = energyDebits.get(index);
        if (!energyLeases.get(index).extractExact(debit.amount())) {
          return FactoryRunResourceResult.STALE;
        }
      }
      energyOutputs.acquire();
      var advanced = run.advanced(level.getGameTime());
      if (advanced == run) {
        return FactoryRunResourceResult.STALE;
      }
      if (advanced.progress() == advanced.duration()) {
        advanced = advanced.finished();
      }
      if (!factory.runState().replaceRunIfSame(threadId, run, advanced)) {
        return FactoryRunResourceResult.STALE;
      }
      committed = true;
      run = advanced;
      return FactoryRunResourceResult.ADVANCED;
    } catch (RuntimeException failure) {
      factory.runCoordinator().warnFailure(threadId, "resource commit", factory.getBlockPos(), failure);
      return FactoryRunResourceResult.STALE;
    } finally {
      resourceTransaction.resolve(committed);
      if (committed) {
        energyOutputs.publish();
        patterns.publish();
        if (additionalResources != null) {
          additionalResources.publish();
        }
        factory.upgradeRuntimeWork().clear(Phase.TICK, threadId);
        UpgradeStartCosts.publish(factory, tickCostLeases);
        if (RecipeLifecyclePublisher.hasListeners(RecipeLifecycleEvents.Type.TICK)) {
          RecipeLifecyclePublisher.advanced(factory, threadId, List.of(beforeTick), List.of(run));
        }
        RecipeResourceTransaction.publishAll(
            energyLeases,
            MachinePortBlockEntity.EnergyStartLease::publish,
            failure -> ModularMachine.LOGGER.warn("Factory energy notification failed", failure));
        factory.setChanged();
      }
    }
  }

  private static FactoryRunResourceResult applyResourceFailure(FactoryControllerBlockEntity factory, String threadId, FrozenRecipeRun run, long tick, FactoryRunResourceResult waiting) {
    var resource = switch (waiting) {
      case WAITING_ENERGY -> RecipeLifecycleEvents.ResourceFailure.ENERGY;
      case WAITING_CHEMICAL -> RecipeLifecycleEvents.ResourceFailure.CHEMICAL;
      default -> RecipeLifecycleEvents.ResourceFailure.FLUID;
    };
    return applyResourceFailure(factory, threadId, run, tick, waiting, resource);
  }

  private static FactoryRunResourceResult applyResourceFailure(FactoryControllerBlockEntity factory, String threadId, FrozenRecipeRun run, long tick, FactoryRunResourceResult waiting, RecipeLifecycleEvents.ResourceFailure resource) {
    return applyResourceFailure(factory, threadId, run, tick, waiting, resource, null);
  }

  private static FactoryRunResourceResult applyResourceFailure(
      FactoryControllerBlockEntity factory,
      String threadId,
      FrozenRecipeRun run,
      long tick,
      FactoryRunResourceResult waiting,
      RecipeLifecycleEvents.ResourceFailure resource,
      RecipeExecutionTicket energyProof) {
    var decision = RecipeLifecyclePublisher.decideResourceFailure(factory, Optional.of(threadId), run, resource);
    if (!factory.canCommitStructure()
        || factory.runSet(threadId).find(run.runId()).orElse(null) != run
        || !stillUnavailable(factory, run, resource, energyProof)) {
      return FactoryRunResourceResult.STALE;
    }
    if (decision == RecipeLifecycleEvents.FailureDecision.DISCARD) {
      PatternInputTransaction patterns = null;
      boolean removed = false;
      try {
        patterns = PatternInputTransaction.release(factory, List.of(run));
        patterns.acquire();
        removed = factory.runState().removeRunIfSame(threadId, run);
      } catch (RuntimeException unavailable) {
        return FactoryRunResourceResult.STALE;
      } finally {
        if (patterns != null) {
          patterns.resolve(removed);
        }
      }
      if (removed) {
        patterns.publish();
        factory.setChanged();
        RecipeLifecyclePublisher.resourceDiscarded(factory, threadId, List.of(run), resource);
      }
      return waiting;
    }
    var adjusted = RecipeLifecyclePublisher.applyFailureDecision(run, tick, decision);
    if (adjusted != run && factory.runState().replaceRunIfSame(threadId, run, adjusted)) {
      factory.setChanged();
      RecipeLifecyclePublisher.resourceFailed(factory, threadId, List.of(run), List.of(adjusted), resource);
    }
    return waiting;
  }

  private static boolean stillUnavailable(FactoryControllerBlockEntity factory, FrozenRecipeRun run, RecipeLifecycleEvents.ResourceFailure resource) {
    return stillUnavailable(factory, run, resource, null);
  }

  private static boolean stillUnavailable(
      FactoryControllerBlockEntity factory,
      FrozenRecipeRun run,
      RecipeLifecycleEvents.ResourceFailure resource,
      RecipeExecutionTicket energyProof) {
    if (resource.type() != ResourceType.ENERGY) {
      return RecipeResourceExecutionRegistry.stillUnavailable(factory, List.of(run), resource.type());
    }
    if (resource == RecipeLifecycleEvents.ResourceFailure.ENERGY) {
      return energyProof != null && RecipeCommitGuard.validate(energyProof);
    }
    return false;
  }

}
