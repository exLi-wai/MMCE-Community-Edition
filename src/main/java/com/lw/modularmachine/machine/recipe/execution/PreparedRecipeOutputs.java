package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Internal unpaid, main-thread output preparation reused by the start
 * transaction.
 */
final class PreparedRecipeOutputs implements AutoCloseable {

    private final RecipeStartPlan plan;
    private final MachineRecipe recipe;
    private final String thread;
    private final UpgradeSnapshot upgrades;
    private final boolean aggregate;
    private final int parallelBase;
    private int instances;
    private final List<PreparedRecipeStart> starts = new ArrayList<>();
    private FrozenRecipeFactory.Preparation draft;
    private RecipeExecutionTicket outputs;
    private ItemOutputLayout.Planning placement;
    private boolean admitted;
    private int remainingBudget;

    PreparedRecipeOutputs(RecipeStartPlan plan, MachineRecipe recipe, String thread, int instances, UpgradeSnapshot upgrades) {
        this.plan = plan;
        this.recipe = recipe;
        this.thread = thread;
        this.upgrades = Objects.requireNonNull(upgrades, "upgrades");
        this.instances = instances;
        parallelBase = plan.source().parallelBase(thread, upgrades);
        aggregate = plan.source().owner() instanceof MachineControllerBlockEntity;
    }

    int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative prepared-output work");
        }
        remainingBudget = budget;
        var source = plan.source();
        source.requireServerThread();
        if (!plan.validateForStart() || !contextCurrent() || draft != null && !draft.callbacksCurrent() || starts.stream().anyMatch(start -> !start.run().preparedItemCallbacksCurrent())) {
            close();
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (admitted) {
            if (!refreshOutputs()) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
            return instances;
        }
        while (instances > 0 && remainingBudget > 0) {
            int requiredRuns = aggregate ? 1 : instances;
            if (starts.size() < requiredRuns) {
                if (draft == null) {
                    var context = RecipeItemPreparation.context(
                            source,
                            ResourceLocation.parse(plan.recipe().id()),
                            aggregate ? Optional.empty() : Optional.of(thread),
                            aggregate ? instances : 1);
                    draft = FrozenRecipeFactory.beginPrepare(
                            ResourceLocation.parse(plan.recipe().id()),
                            recipe,
                            source.definitionEpoch(),
                            source.level().registryAccess(),
                            source.allHatches(),
                            source.level().getGameTime(),
                            upgrades,
                            source.inputGroup(),
                            aggregate ? instances : 1,
                            source.dynamicLengths(),
                            context,
                            source.componentSelectorBindings(),
                            parallelBase);
                    remainingBudget--;
                } else {
                    remainingBudget -= draft.advance(remainingBudget);
                    if (draft.complete()) {
                        starts.add(draft.result());
                        draft.close();
                        draft = null;
                    }
                }
                if (!plan.validateForStart() || !contextCurrent() || draft != null && !draft.callbacksCurrent() || starts.stream().anyMatch(start -> !start.run().preparedItemCallbacksCurrent())) {
                    close();
                    throw new UpgradeRecipeCheckHandlers.StaleException();
                }
                continue;
            }
            if (placement == null) {
                outputs = RecipeExecutionTicket.captureOutputs(source.owner())
                        .orElseThrow(UpgradeRecipeCheckHandlers.StaleException::new);
                var claims = new ArrayList<RecipeCandidate.Output<ItemResourceKey>>();
                starts.forEach(start -> claims.addAll(start.run().startOutputClaims(source.level().registryAccess())));
                if (claims.isEmpty()) {
                    admitted = true;
                    return instances;
                }
                var keys = new HashSet<ItemResourceKey>();
                claims.forEach(claim -> keys.add(claim.key()));
                placement = new ItemOutputLayout(outputs, keys)
                        .plan(RecipeCandidate.outputOnly(plan.recipe().id() + "/prepared_outputs", claims));
            }
            if (!refreshOutputs()) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
            var result = placement.advance(remainingBudget);
            remainingBudget -= result.workUsed();
            if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                return -1;
            }
            if (result.status() == RecipePlanner.Status.SELECTED) {
                admitted = true;
                return instances;
            }
            // Modifiers may depend on the requested count, so capacity is not monotonic.
            instances--;
            placement = null;
            if (aggregate) {
                starts.clear();
            } else if (!starts.isEmpty()) {
                starts.removeLast();
            }
        }
        return instances == 0 ? 0 : -1;
    }

    boolean matches(MachineRecipe definition, UpgradeSnapshot actualUpgrades, String actualThread) {
        return recipe == definition && upgrades.equals(actualUpgrades) && Objects.equals(thread, actualThread);
    }

    List<PreparedRecipeStart> starts(int requested, MachineRecipe definition, UpgradeSnapshot actualUpgrades, String actualThread) {
        if (!matches(definition, actualUpgrades, actualThread) || !contextCurrent()) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (!admitted || requested != instances) {
            throw new IllegalStateException("Modified outputs have not passed admission");
        }
        return List.copyOf(starts);
    }

    boolean admittedWithin(int limit) {
        return admitted && instances <= limit;
    }

    boolean rejected() {
        return instances == 0;
    }

    boolean current(int requested) {
        return admitted && instances == requested && contextCurrent() && refreshOutputs() && starts.stream().allMatch(start -> start.run().preparedItemCallbacksCurrent());
    }

    int remainingBudget() {
        return remainingBudget;
    }

    private boolean contextCurrent() {
        if (aggregate) {
            return ((MachineControllerBlockEntity) plan.source().owner()).upgradeSnapshotCurrent(upgrades);
        }
        var current = ((FactoryControllerBlockEntity) plan.source().owner()).scheduler().channel(thread);

        return current != null && current.parallelLimit() == parallelBase && upgrades.equals(current.upgradeSnapshot());
    }

    private boolean refreshOutputs() {
        if (outputs == null) {
            return false;
        }
        var refreshed = outputs.currentForCommit();
        if (refreshed.isEmpty()) {
            return false;
        }
        outputs = refreshed.orElseThrow();
        return true;
    }

    @Override
    public void close() {
        if (draft != null) {
            draft.close();
            draft = null;
        }
        starts.clear();
        outputs = null;
        placement = null;
        admitted = false;
    }
}
