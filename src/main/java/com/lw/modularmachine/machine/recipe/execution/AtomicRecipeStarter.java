package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.ResourcePortComponent;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.ingredient.ItemSlotRef;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.controller.ControllerRunState;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.blockentity.UpgradeBusBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import java.util.Optional;

/**
 * Main-thread in-memory atomicity for owned item buses plus the controller's
 * paid run record.
 */
public final class AtomicRecipeStarter {
  private AtomicRecipeStarter() {
  }

  public enum Result {
    STARTED,
    STARTED_WITH_NOTIFICATION_ERROR,
    ALREADY_RUNNING,
    BUSY,
    STALE,
    CHECK_REJECTED,
    UNMANAGED_RECIPE,
    FAILED;

    public boolean committed() {
      return this == STARTED || this == STARTED_WITH_NOTIFICATION_ERROR;
    }
  }

  public static Result start(RecipeStartPlan plan) {
    return start(plan, MachineConfig.RECIPE_OUTPUT_WORK.get());
  }

  static Result start(RecipeStartPlan plan, int budget) {
    if (budget < 0) {
      throw new IllegalArgumentException("Negative recipe start budget");
    }
    Objects.requireNonNull(plan, "plan");
    plan.source().requireServerThread();
    var controller = plan.source().controller();
    if (controller.recipeStartInProgress()) {
      return Result.BUSY;
    }
    if (controller.runningRecipe().isPresent()) {
      return Result.ALREADY_RUNNING;
    }
    if (!controller.schemaSupported() || controller.isRemoved()) {
      return Result.STALE;
    }
    if (budget == 0) {
      return Result.BUSY;
    }
    // A structure predicate can reenter this controller during validation.
    try (var owner = controller.runState().tryAcquireStart()) {
      return owner == null ? Result.STALE : start(plan, budget, owner);
    }
  }

  private static Result start(RecipeStartPlan plan, int budget, ControllerRunState.RunStartLease owner) {
    var controller = plan.source().controller();
    if (!plan.validateForStart()) {
      var source = plan.source();
      if (plan.catalog().isCurrent() && source.revalidateStructure() && itemPortsBusy(source)) {
        return Result.BUSY;
      }
      return Result.STALE;
    }
    var nativeRecipe = MachineRecipeService.definitionForStart(controller, plan);
    if (nativeRecipe.isEmpty()) {
      return Result.UNMANAGED_RECIPE;
    }
    if (!nativeRecipe.orElseThrow().executionOptions().threadName().isEmpty()) {
      return Result.STALE;
    }
    if (RecipeResourceRequirements.missing(plan.source(), nativeRecipe.orElseThrow()).isPresent()) {
      return Result.STALE;
    }
    var checks = plan.advanceFactoryChecks(controller, "main", budget);
    budget -= checks.workUsed();
    if (checks.status() == UpgradeRecipeCheckHandlers.Status.PENDING) {
      return Result.BUSY;
    }
    if (checks.status() != UpgradeRecipeCheckHandlers.Status.ALLOWED) {
      return checks.status() == UpgradeRecipeCheckHandlers.Status.ERROR ? Result.FAILED : Result.STALE;
    }
    int limit = Math.min(plan.source().parallelLimit(), UpgradeStartCosts.maxRuns(controller));
    if (limit < 1) {
      return Result.STALE;
    }
    int instances;
    try {
      instances = plan.prepareParallel(nativeRecipe.orElseThrow(), limit, budget);
      budget = plan.parallelBudgetRemaining();
    } catch (UpgradeRecipeCheckHandlers.StaleException stale) {
      return Result.STALE;
    } catch (RecipeItemPayments.InconclusiveAllocationException inconclusive) {
      throw inconclusive;
    } catch (RuntimeException failed) {
      ModularMachine.LOGGER.warn("Recipe output preparation failed at {}", controller.getBlockPos(), failed);
      return Result.FAILED;
    }
    if (instances < 0) {
      return Result.BUSY;
    }
    if (instances == 0) {
      return plan.modifiedOutputsRejected() ? Result.CHECK_REJECTED : Result.STALE;
    }
    var startup = plan.prepareFactoryStartup(controller, "main", instances);
    var startupResult = startup.advance(budget);
    if (startupResult.status() == UpgradeStartCosts.Status.PENDING) {
      return Result.BUSY;
    }
    if (startupResult.status() != UpgradeStartCosts.Status.READY || !startup.payable()) {
      return startupResult.status() == UpgradeStartCosts.Status.ERROR ? Result.FAILED : Result.STALE;
    }
    budget -= startupResult.workUsed();
    var inputs = plan.scaled(instances, budget);
    if (!inputs.complete()) {
      return Result.BUSY;
    }
    budget -= inputs.workUsed();
    var effectivePlan = inputs.plan();
    if (effectivePlan == null) {
      return Result.STALE;
    }
    if (itemPortsBusy(effectivePlan.source())) {
      return Result.BUSY;
    }
    var leases = new ArrayList<ResourcePortComponent.ItemStartLease>();
    var fluidLeases = new HashMap<String, ResourcePortComponent.FluidStartLease>();
    RecipeResourceExecutionRegistry.Prepared additionalResources = null;
    var patterns = new PatternInputTransaction();
    var upgradeLeases = new ArrayList<UpgradeBusBlockEntity.StartCostLease>();
    var resourceTransaction = new RecipeResourceTransaction();
    resourceTransaction.phase().enlist(patterns);
    var itemResources = resourceTransaction.phase();
    var fluidResources = resourceTransaction.phase();
    resourceTransaction.phase().track(upgradeLeases, UpgradeBusBlockEntity.StartCostLease::resolve);
    resourceTransaction.phase().enlist(owner, ControllerRunState.RunStartLease::resolve);
    var additionalResourcePhase = resourceTransaction.phase();
    boolean committed = false;
    FrozenRecipeRun startedRun = null;
    try {
      var checked = effectivePlan.checkedTicket();
      if (checked.isEmpty()
          || RecipeResourceRequirements.missing(checked.orElseThrow(), nativeRecipe.orElseThrow()).isPresent()) {
        return Result.STALE;
      }
      // Replacements must start from the same fresh contents whose revision is
      // acquired below, including quantities added or removed during planning.
      var ports = indexPorts(checked.orElseThrow());
      int resourceBudget = budget;
      var outputCheck = plan
          .prepareStartOutputs(nativeRecipe.orElseThrow(), checked.orElseThrow(), instances, resourceBudget, false);
      if (outputCheck.status() == RecipeResourcePlanning.Status.PENDING) {
        return Result.BUSY;
      }
      if (outputCheck.status() != RecipeResourcePlanning.Status.READY) {
        return Result.STALE;
      }
      // Allocation, codecs, predicates and callbacks precede inventory leases.
      resourceBudget -= outputCheck.workUsed();
      var startPreparation = plan.prepareStarts(
          nativeRecipe.orElseThrow(),
          checked.orElseThrow(),
          plan.source().ordinaryUpgrades(),
          1,
          instances,
          null,
          resourceBudget);
      resourceBudget -= startPreparation.workUsed();
      if (!startPreparation.complete()) {
        return Result.BUSY;
      }
      var preparedStart = startPreparation.starts().getFirst();
      var run = preparedStart.run();
      var fluidInputs = plan.prepareFluidInputs(
          nativeRecipe.orElseThrow(),
          checked.orElseThrow(),
          List.of(preparedStart),
          true,
          resourceBudget);
      resourceBudget -= fluidInputs.workUsed();
      if (fluidInputs.status() == StartupFluidAllocation.Status.PENDING) {
        return Result.BUSY;
      }
      if (fluidInputs.status() != StartupFluidAllocation.Status.READY) {
        return Result.STALE;
      }
      var fluidDebits = fluidInputs.debits();
      var paidStart = plan.preparePaidResources(checked.orElseThrow(), List.of(preparedStart), resourceBudget);
      if (paidStart.status() == RecipeResourcePlanning.Status.PENDING) {
        return Result.BUSY;
      }
      additionalResources = paidStart.prepared();
      if (additionalResources == null) {
        return Result.STALE;
      }
      additionalResourcePhase.enlist(additionalResources);
      var inputCheck = RecipeItemPreparation.checkInputs(
          nativeRecipe.orElseThrow(),
          checked.orElseThrow(),
          Optional.empty(),
          instances,
          run,
          effectivePlan.inputAllocation());
      if (inputCheck != RecipeItemCallbackService.InputCheck.ALLOWED) {
        if (!plan.factoryAdmissionCurrent(controller, "main") || !startup.current() || !plan.catalog().isCurrent()) {
          return Result.STALE;
        }
        return switch (inputCheck) {
          case REJECTED -> Result.CHECK_REJECTED;
          case ERROR -> Result.FAILED;
          default -> Result.STALE;
        };
      }
      startedRun = run;
      var replacements = prepareItemDeductions(effectivePlan, ports, patterns);
      if (replacements == null) {
        return Result.STALE;
      }
      if (!RecipeItemPayments.apply(
          checked.orElseThrow(),
          nativeRecipe.orElseThrow(),
          instances,
          true,
          plan.inputChanceSeed(),
          replacements,
          effectivePlan.inputAllocation())) {
        return Result.STALE;
      }
      if (!plan.factoryAdmissionCurrent(controller, "main")
          || !startup.current()
          || !additionalResources.current()
          || !plan.preparedOutputsCurrent(instances)
          || !run.preparedItemCallbacksCurrent()) {
        return Result.STALE;
      }
      // No external callbacks, codecs, equality predicates or world writes after
      // acquisition.
      patterns.bindStart(checked.orElseThrow(), List.of(run));
      for (var debit : fluidDebits) {
        var port = debit.port();
        if (port.patternInput()) {
          patterns.consumeFluid(port, debit.amount());
        }
      }
      additionalResources.addPatterns(patterns);
      if (!plan.startOutputsCurrent(nativeRecipe.orElseThrow(), instances, false)
          || !RecipeCommitGuard.validate(checked.orElseThrow())
          || !effectivePlan.selectionCurrentForPayment()) {
        return Result.STALE;
      }
      patterns.acquire();
      startup.acquireInto(upgradeLeases);
      additionalResources.acquire();
      if (!run.preparedItemCallbacksCurrent()) {
        return Result.STALE;
      }
      for (var port : checked.orElseThrow().ports()) {
        if (!port.patternInput() && port.kind().resource() == ResourceType.ITEM) {
          leases.add(
              itemResources.enlist(
                  port.identity().resources().acquireItemStart(port.revision()),
                  ResourcePortComponent.ItemStartLease::resolve));
        } else if (!port.patternInput() && port.kind() == PortKind.FLUID_INPUT && !fluidDebits.isEmpty()) {
          fluidLeases.put(
              port.partId(),
              fluidResources.enlist(
                  port.identity().resources().acquireFluidStart(port.revision(), port.tankIndex()),
                  ResourcePortComponent.FluidStartLease::resolve));
        }
      }
      int index = 0;
      for (var port : checked.orElseThrow().ports()) {
        if (!port.patternInput() && port.kind().resource() == ResourceType.ITEM) {
          var replacement = replacements.get(port.partId());
          if (replacement != null) {
            leases.get(index).replacePrepared(replacement);
          }
          index++;
        }
      }
      for (var debit : fluidDebits) {
        if (!debit.port().patternInput() && !fluidLeases.get(debit.port().partId()).drainExact(debit.amount())) {
          return Result.STALE;
        }
      }
      owner.install(run);
      committed = true;
    } catch (UpgradeRecipeCheckHandlers.StaleException stale) {
      return Result.STALE;
    } catch (RecipeItemPayments.InconclusiveAllocationException inconclusive) {
      throw inconclusive;
    } catch (RuntimeException failure) {
      ModularMachine.LOGGER
          .warn("Recipe start aborted before resource commit at {}", controller.getBlockPos(), failure);
      return Result.FAILED;
    } finally {
      resourceTransaction.resolve(committed);
    }
    patterns.publish();
    additionalResources.publish();
    UpgradeStartCosts.publish(controller, upgradeLeases);
    boolean warning = false;
    try {
      controller.setChanged();
    } catch (RuntimeException error) {
      warning = true;
      ModularMachine.LOGGER.warn("Committed run dirty notification failed", error);
    }
    UpgradeLifecyclePublisher.recipeStarted(controller, "main", List.of(startedRun));
    warning |= RecipeResourceTransaction.publishAll(
        leases,
        ResourcePortComponent.ItemStartLease::publish,
        error -> ModularMachine.LOGGER.warn("Committed item-bus notification failed", error));
    warning |= RecipeResourceTransaction.publishAll(
        fluidLeases.values(),
        ResourcePortComponent.FluidStartLease::publish,
        error -> ModularMachine.LOGGER.warn("Committed fluid-input notification failed", error));
    return warning ? Result.STARTED_WITH_NOTIFICATION_ERROR : Result.STARTED;
  }

  private static Map<String, RecipePortSnapshot> indexPorts(RecipeExecutionTicket ticket) {
    var ports = new HashMap<String, RecipePortSnapshot>();
    for (var port : ticket.ports()) {
      ports.put(port.partId(), port);
    }

    return ports;
  }

  private static boolean itemPortsBusy(RecipeExecutionTicket ticket) {
    for (var port : ticket.ports()) {
      if (!port.patternInput()
          && port.kind().resource() == ResourceType.ITEM
          && port.identity().resources().itemStartInProgress()
          && port.sameLiveStamp(ticket.level())) {
        return true;
      }
    }

    return false;
  }

  /**
   * Prepares item replacements and pattern claims without acquiring resources.
   */
  private static Map<String, NonNullList<ItemStack>> prepareItemDeductions(RecipeStartPlan plan, Map<String, RecipePortSnapshot> ports, PatternInputTransaction patterns) {
    Map<String, NonNullList<ItemStack>> replacements = new HashMap<>();
    var deductions = new HashSet<ItemSlotRef>();
    for (var deduction : plan.deductions()) {
      var ref = deduction.slot();
      var port = ports.get(ref.partId());
      if (port == null || port.kind() != PortKind.ITEM_INPUT || !deductions.add(ref)) {
        return null;
      }
      if (port.patternInput()) {
        if (!port.matchesItem(ref.slot(), deduction.key())) {
          return null;
        }
        patterns.consumeItem(port, deduction.slot().slot(), deduction.count());
        continue;
      }
      var contents = replacements.computeIfAbsent(ref.partId(), ignored -> port.copyItemContents());
      if (ref.slot() >= contents.size()) {
        return null;
      }
      var before = contents.get(ref.slot());
      if (!deduction.key().matches(before) || before.getCount() < deduction.count()) {
        return null;
      }
      contents.set(ref.slot(), before.copyWithCount(Math.toIntExact(before.getCount() - deduction.count())));
    }

    return replacements;
  }

}
