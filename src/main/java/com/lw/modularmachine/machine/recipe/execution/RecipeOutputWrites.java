package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceStartLeases;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Prepared completion writes. The host owns the commit decision and publication
 * point.
 */
final class RecipeOutputWrites {

    enum Scope {
        ALL_ITEM_OUTPUTS,
        PLANNED_TARGETS
    }

    private final RecipeResourceTransaction.Phase itemResources;
    private final RecipeResourceTransaction.Phase fluidResources;
    private final Map<String, ResourceStartLeases.ItemStartLease> items;
    private final Map<String, ResourceStartLeases.FluidStartLease> fluids;
    private final Scope scope;

    RecipeOutputWrites(RecipeResourceTransaction transaction, Scope scope) {
        this.scope = scope;
        itemResources = transaction.phase();
        fluidResources = transaction.phase();
        // Retain the existing notification iteration order for each scope.
        items = scope == Scope.PLANNED_TARGETS ? new LinkedHashMap<>() : new HashMap<>();
        fluids = scope == Scope.PLANNED_TARGETS ? new LinkedHashMap<>() : new HashMap<>();
    }

    void reserve(RecipeExecutionTicket checked, Map<String, ItemOutputLayout.Replacement> replacements, Map<String, FluidOutputLayout.Addition> additions) {
        for (var hatch : checked.hatches()) {
            var id = hatch.partId();
            if (scope == Scope.ALL_ITEM_OUTPUTS ? hatch.kind() == HatchKind.ITEM_OUTPUT : replacements.containsKey(id)) {
                items.put(
                        id,
                        itemResources.enlist(
                                hatch.resources().items().acquire(hatch.revision()),
                                ResourceStartLeases.ItemStartLease::resolve));
            }
            if (additions.containsKey(id)) {
                fluids.put(
                        id,
                        fluidResources.enlist(
                                RecipeFluidLeases.acquire(hatch, HatchKind.FLUID_OUTPUT),
                                ResourceStartLeases.FluidStartLease::resolve));
            }
        }
    }

    boolean apply(RecipeExecutionTicket checked, Map<String, ItemOutputLayout.Replacement> replacements, Map<String, FluidOutputLayout.Addition> additions) {
        if (scope == Scope.ALL_ITEM_OUTPUTS) {
            for (var hatch : checked.hatches()) {
                var id = hatch.partId();
                if (!replace(id, replacements.get(id)) || !fill(id, additions.get(id))) {
                    return false;
                }
            }
            return true;
        }
        for (var entry : replacements.entrySet()) {
            if (!replace(entry.getKey(), entry.getValue())) {
                return false;
            }
        }
        for (var entry : additions.entrySet()) {
            if (!fill(entry.getKey(), entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private boolean replace(String id, ItemOutputLayout.Replacement replacement) {
        if (replacement == null) {
            return true;
        }
        var lease = items.get(id);
        if (lease == null) {
            return false;
        }
        lease.replacePrepared(replacement.items());
        return true;
    }

    private boolean fill(String id, FluidOutputLayout.Addition addition) {
        var lease = fluids.get(id);
        return addition == null || lease != null && lease.fillExact(addition.stack());
    }

    void publish() {
        RecipeResourceTransaction.publishAll(
                items.values(),
                ResourceStartLeases.ItemStartLease::publish,
                failure -> ModularMachine.LOGGER.warn("Committed item output notification failed", failure));
        RecipeResourceTransaction.publishAll(
                fluids.values(),
                ResourceStartLeases.FluidStartLease::publish,
                failure -> ModularMachine.LOGGER.warn("Committed fluid output notification failed", failure));
    }
}
