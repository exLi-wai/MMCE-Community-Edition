package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Checks the original four freeze tables without constructing a second scaled declaration. */
final class ChemicalAdmissionScaling implements RecipeResourcePlanning {

    private ChemicalRecipeData data;
    private final int instances;
    private Map<ChemicalResourceKey, Long> totals = new HashMap<>();
    private int category;
    private int row;
    private Status status = Status.PENDING;
    private boolean closed;

    ChemicalAdmissionScaling(ChemicalRecipeData data, int instances) {
        if (instances < 1) {
            throw new IllegalArgumentException("Chemical instances must be positive");
        }
        this.data = Objects.requireNonNull(data, "data");
        this.instances = instances;
        if (data.isEmpty()) {
            status = Status.READY;
        }
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int budget) {
        if (closed) {
            throw new IllegalStateException("Chemical admission scaling is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative Chemical scaling budget");
        }
        int used = 0;
        try {
            while (status == Status.PENDING && used < budget) {
                used++;
                var rows = switch (category) {
                    case 0 -> data.inputs();
                    case 1 -> data.outputs();
                    case 2 -> data.perTick();
                    default -> data.perTickOutputs();
                };
                if (row == rows.size()) {
                    row = 0;
                    category++;
                    totals = new HashMap<>();
                    if (category == 4) {
                        status = Status.READY;
                        data = null;
                        totals = Map.of();
                    }
                    continue;
                }
                var scaled = rows.get(row++).scaled(instances);
                if (category != 1 || !scaled.ignoreOutputCheck()) {
                    totals.merge(new ChemicalResourceKey(scaled.chemical(), scaled.selector()), scaled.amount(), Math::addExact);
                }
            }
            return new Progress(status, used);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void close() {
        closed = true;
        data = null;
        totals = Map.of();
    }
}
