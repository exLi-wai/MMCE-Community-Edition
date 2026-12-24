package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.machine.recipe.search.ChemicalOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;

import java.util.ArrayList;
import java.util.List;

/** Detached admission rows and the exact output layout share the caller's remaining work. */
final class ChemicalAdmissionPlanning implements RecipeResourcePlanning {

    private ChemicalRecipeData data;
    private ChemicalOutputLayout layout;
    private final int instances;
    private final List<RecipeCandidate.Output<ChemicalResourceKey>> claims = new ArrayList<>();
    private ChemicalOutputLayout.Planning outputs;
    private int category;
    private int row;
    private Status status = Status.PENDING;
    private boolean closed;

    ChemicalAdmissionPlanning(ChemicalRecipeData data, int instances, ChemicalOutputLayout layout) {
        if (instances < 1) {
            throw new IllegalArgumentException("Chemical instances must be positive");
        }
        this.data = data;
        this.instances = instances;
        this.layout = layout;
        if (data.perTick().isEmpty() && data.perTickOutputs().isEmpty() && data.outputs().isEmpty()) {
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
            throw new IllegalStateException("Chemical admission planning is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative Chemical admission budget");
        }
        int used = 0;
        while (status == Status.PENDING && used < budget) {
            if (category < 3) {
                var rows = switch (category) {
                    case 0 -> data.perTick();
                    case 1 -> data.perTickOutputs();
                    default -> data.outputs();
                };
                if (row == rows.size()) {
                    category++;
                    row = 0;
                    continue;
                }
                used++;
                var requirement = rows.get(row++);
                if (category < 2) {
                    // Even zero-chance tick rows must fit the frozen long representation.
                    requirement.scaled(instances);
                } else if (requirement.chance() == 1 && !requirement.ignoreOutputCheck()) {
                    var scaled = requirement.scaled(instances);
                    claims.add(new RecipeCandidate.Output<>(
                            new ChemicalResourceKey(scaled.chemical(), scaled.selector()), scaled.amount()));
                }
                continue;
            }
            if (outputs == null) {
                used++;
                outputs = layout.planClaims(claims);
                claims.clear();
                data = null;
                layout = null;
            }
            if (outputs.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && used < budget) {
                var progress = outputs.advance(budget - used);
                used += progress.workUsed();
            }
            status = switch (outputs.status()) {
                case SELECTED -> Status.READY;
                case NO_MATCH -> Status.REJECTED;
                case BUDGET_EXHAUSTED -> Status.PENDING;
            };
            if (status == Status.PENDING) {
                return new Progress(status, used);
            }
        }
        return new Progress(status, used);
    }

    @Override
    public void close() {
        closed = true;
        claims.clear();
        data = null;
        layout = null;
        outputs = null;
    }
}
