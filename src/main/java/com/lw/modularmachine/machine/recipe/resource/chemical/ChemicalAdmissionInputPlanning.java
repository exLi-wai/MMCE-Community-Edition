package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Four-table checks and ordinary input allocation share one read-only admission allowance. */
final class ChemicalAdmissionInputPlanning implements RecipeResourcePlanning {

    private Supplier<RecipeExecutionTicket> fresh;
    private ChemicalRecipeData data;
    private final int instances;
    private ChemicalAdmissionScaling scaling;
    private ChemicalInputPlanning inputs;
    private Status status = Status.PENDING;
    private boolean closed;

    ChemicalAdmissionInputPlanning(Supplier<RecipeExecutionTicket> fresh, ChemicalRecipeData data, int instances) {
        this.fresh = Objects.requireNonNull(fresh, "fresh");
        this.data = Objects.requireNonNull(data, "data");
        this.instances = instances;
        scaling = new ChemicalAdmissionScaling(data, instances);
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int budget) {
        if (closed) {
            throw new IllegalStateException("Chemical input admission is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative Chemical input admission budget");
        }
        if (status != Status.PENDING || budget == 0) {
            return new Progress(status, 0);
        }
        int used = 0;
        try {
            if (scaling != null) {
                used += scaling.advance(budget).workUsed();
                if (scaling.status() == Status.PENDING || used == budget) {
                    return new Progress(status, used);
                }
                used++;
                var ticket = Objects.requireNonNull(fresh.get(), "fresh Chemical admission ticket");
                // Input rows still come from the original declaration. The existing
                // cursor applies instances once; paid-start frozen data uses its separate
                // preparePaid entry and never traverses this admission-only adapter.
                inputs = new ChemicalInputPlanning(ticket, List.of(new RecipeResourceExecution.Input<>(ticket, data, instances)));
                scaling.close();
                scaling = null;
                fresh = null;
                data = null;
            }
            if (used < budget) {
                var result = inputs.advance(budget - used);
                used += result.workUsed();
                status = result.status();
            }
            return new Progress(status, used);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            if (scaling != null) {
                scaling.close();
                scaling = null;
            }
            if (inputs != null) {
                inputs.close();
                inputs = null;
            }
            fresh = null;
            data = null;
        }
    }
}
