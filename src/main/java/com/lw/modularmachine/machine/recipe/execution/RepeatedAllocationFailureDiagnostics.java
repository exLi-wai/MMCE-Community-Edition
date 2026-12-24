package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;

import java.util.Objects;

/**
 * Counts consecutive bounded item-allocation failures for diagnostics only.
 * The count never changes search results or retries and must be reset by the
 * owner when its inputs or catalog changes. Callback, preparation and upgrade
 * epochs scope the next recorded failure even after its search was discarded.
 */
public final class RepeatedAllocationFailureDiagnostics {

    private static final int REPEAT_LOG_INTERVAL = 16;

    public record Update(int attempts, boolean logRepeatedFailure) {}

    record FailureScope(
                        RecipeItemPayments.InconclusiveAllocationException.Kind kind,
                        String recipeId,
                        long itemCallbackEpoch,
                        long preparationEpoch,
                        long upgradeEpoch) {}

    private FailureScope scope;
    private int attempts;

    public Update record(RecipeItemPayments.InconclusiveAllocationException failure) {
        Objects.requireNonNull(failure, "failure");
        return record(new FailureScope(
                failure.kind(),
                failure.recipeId().orElse(null),
                RecipeItemCallbackService.epoch(),
                RecipePreparationHandlers.epoch(),
                UpgradeCatalogService.snapshot().epoch()));
    }

    Update record(FailureScope nextScope) {
        Objects.requireNonNull(nextScope, "nextScope");
        if (!nextScope.equals(scope)) {
            scope = nextScope;
            attempts = 0;
        }
        attempts++;
        return new Update(attempts, attempts > 1 && attempts % REPEAT_LOG_INTERVAL == 0);
    }

    public void reset() {
        scope = null;
        attempts = 0;
    }
}
