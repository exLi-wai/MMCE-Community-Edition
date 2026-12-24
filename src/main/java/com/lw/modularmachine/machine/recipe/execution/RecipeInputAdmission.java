package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

/**
 * Plan-owned main-thread admission over one captured input problem. Reuses
 * selected physical matches, never samples payments, and owns no leases.
 */
final class RecipeInputAdmission {

    private final RecipeExecutionTicket ticket;
    private final MachineRecipe definition;
    private final RecipeCandidate<ItemResourceKey> candidate;
    private final boolean aggregate;
    private final RecipeItemInputAllocation selected;
    private final ParallelAdmissionSearch search;
    private RecipeItemInputAllocation.Cursor ordinary;
    private RecipeItemPayments.AllocationCursor special;

    RecipeInputAdmission(RecipeExecutionTicket ticket, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, int maximum, boolean aggregate, RecipeItemInputAllocation selected) {
        this.ticket = ticket;
        this.candidate = candidate;
        this.definition = definition;
        this.aggregate = aggregate;
        this.selected = selected;
        search = new ParallelAdmissionSearch(maximum, this::prepareProbe);
    }

    int advance(int budget) {
        return search.advance(budget);
    }

    int remainingBudget() {
        return search.remainingBudget();
    }

    private RecipeResourcePlanning prepareProbe(int instances) {
        if (definition.itemPayments().isEmpty()) {
            if (ordinary != null && ordinary.reusable()) {
                ordinary.retarget(instances);
            } else {
                if (ordinary != null) {
                    ordinary.close();
                }
                ordinary = RecipeItemInputAllocation.beginBatch(candidate, definition, ticket, instances, aggregate, selected);
            }
            var allocation = ordinary;
            return new RecipeResourcePlanning() {

                @Override
                public Status status() {
                    if (!allocation.complete()) {
                        return Status.PENDING;
                    }
                    return allocation.allocation().isPresent() ? Status.READY : Status.REJECTED;
                }

                @Override
                public Progress advance(int workBudget) {
                    int used = allocation.advance(workBudget);
                    return new Progress(status(), used);
                }
            };
        }
        if (special != null) {
            special.close();
        }
        var allocation = RecipeItemPayments.beginBatchAllocation(ticket, candidate, definition, instances, aggregate, selected);
        special = allocation;
        return new RecipeResourcePlanning() {

            @Override
            public Status status() {
                if (!allocation.complete()) {
                    return Status.PENDING;
                }
                return allocation.allocation().isPresent() ? Status.READY : Status.REJECTED;
            }

            @Override
            public Progress advance(int workBudget) {
                // A bounded proof failure must escape to its owner, never become a
                // rejected monotone probe or an artificial zero input capacity.
                int used = allocation.advance(workBudget);

                return new Progress(status(), used);
            }
        };
    }

    void close() {
        if (ordinary != null) {
            ordinary.close();
            ordinary = null;
        }
        if (special != null) {
            special.close();
            special = null;
        }
    }
}
