package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.controller.ProductionGate;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;

import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/** Live server-thread inputs to search and admission. Never passed to detached solvers. */
public interface RecipePlanningHost extends UpgradeBusOwner, ProductionGate {

    /** Null leaves thread selection to the starter. */
    String defaultRecipeThread();

    boolean recipeThreadAllowed(String threadId, ResourceLocation recipe, RecipeExecutionOptions options);

    int planningParallelLimit(String threadId, int capturedLimit);

    /** A factory applies its start budget when admitting the batch, after ingredient selection. */
    default int ingredientParallelLimit(int limit) {
        return limit;
    }

    /** A single paid run carries the full number of admitted instances. */
    interface Ordinary extends RecipePlanningHost {

        @Override
        default String defaultRecipeThread() {
            return "main";
        }

        @Override
        default boolean recipeThreadAllowed(String threadId, ResourceLocation recipe, RecipeExecutionOptions options) {
            return options.threadName().isEmpty();
        }

        @Override
        default int planningParallelLimit(String threadId, int capturedLimit) {
            return capturedLimit;
        }

        @Override
        default int ingredientParallelLimit(int limit) {
            return Math.min(limit, UpgradeStartCosts.maxRuns(this));
        }

        void refreshUpgradeSources();

        UpgradeSnapshot upgradeSnapshot();

        boolean upgradeSnapshotCurrent(UpgradeSnapshot expected);

        Optional<FrozenRecipeRun> runningRecipe();

        boolean recipeStartInProgress();
    }

    /** Each admitted instance has its own paid run, even on the same named thread. */
    interface Factory extends RecipePlanningHost {

        @Override
        default String defaultRecipeThread() {
            return null;
        }

        @Override
        default int planningParallelLimit(String threadId, int capturedLimit) {
            // A raw search cannot constrain parallelism until the starter chooses a thread.
            return threadId == null ? Integer.MAX_VALUE : effectiveParallelLimit(threadId);
        }

        /** Full-directory version retained for configuration and reload checks. */
        long threadConfigurationRevision();

        /** Null denotes a raw search which has not selected its thread yet. */
        default long threadConfigurationRevision(String threadId) {
            return threadConfigurationRevision();
        }

        int effectiveParallelLimit(String threadId);

        boolean upgradeRestrictionsCurrent();

        UpgradeSnapshot patternUpgrades(String threadId);

        RecipeExecutionTicket.TickCache tickResourceTickets();
    }
}
