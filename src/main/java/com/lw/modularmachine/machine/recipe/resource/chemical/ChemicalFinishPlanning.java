package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.ChemicalTransactions;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeOutputClaims;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.search.ChemicalOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;

import java.util.List;
import java.util.Set;

/**
 * Paid completion draws survive output-ticket replacement; placement remains
 * ticket-local.
 */
final class ChemicalFinishPlanning implements RecipeResourceExecution.Output {

    private RecipeExecutionTicket source;
    private List<RecipeResourceExecution.Run<ChemicalRecipeData>> runs;
    private RecipeOutputClaims<ChemicalResourceKey> claims = new RecipeOutputClaims<>();
    private ChemicalOutputLayout.Planning layout;
    private Status status = Status.PENDING;
    private int runIndex;
    private int rowIndex;
    private boolean closed;

    ChemicalFinishPlanning(RecipeExecutionTicket source, List<RecipeResourceExecution.Run<ChemicalRecipeData>> runs) {
        this.source = source;
        this.runs = runs;
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int budget) {
        if (closed || budget < 0) {
            throw new IllegalArgumentException("Closed Chemical finish plan or negative budget");
        }
        source.requireServerThread();
        int used = 0;
        try {
            while (status == Status.PENDING && used < budget) {
                if (runIndex < runs.size()) {
                    var run = runs.get(runIndex).run();
                    if (!run.chemicalOutputsReady()) {
                        used += run.advanceChemicalOutputs(budget - used);
                        if (!run.chemicalOutputsReady() || used == budget) {
                            break;
                        }
                    }
                    var rows = run.chemicalOutputs();
                    used++;
                    if (rowIndex == rows.size()) {
                        runIndex++;
                        rowIndex = 0;
                    } else {
                        var row = rows.get(rowIndex++);
                        claims.add(new ChemicalResourceKey(row.chemical(), row.selector()), row.amount(), row.ignoreOutputCheck());
                    }
                } else if (layout == null) {
                    used++;
                    layout = new ChemicalOutputLayout(source).planClaims(claims.freeze());
                    status = convert(layout.status());
                } else {
                    var progress = layout.advance(budget - used);
                    used += progress.workUsed();
                    status = convert(progress.status());
                }
            }

            return new Progress(status, used);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void addDiscardedOutputHatches(Set<RequiredHatch> hatches) {
        if (layout != null) {
            layout.discardedOverflow().forEach(key -> hatches.add(new RequiredHatch(HatchKind.CHEMICAL_OUTPUT, key.selector())));
        }
    }

    @Override
    public PreparedRecipeResource prepared(RecipeExecutionTicket checked) {
        if (closed || status != Status.READY || !source.canRebindPreparation(checked)) {
            return null;
        }
        return ChemicalTransactions.outputs(checked, layout.additions());
    }

    private static Status convert(RecipePlanner.Status state) {
        return switch (state) {
            case SELECTED -> Status.READY;
            case NO_MATCH -> Status.REJECTED;
            case BUDGET_EXHAUSTED -> Status.PENDING;
        };
    }

    @Override
    public void close() {
        closed = true;
        source = null;
        runs = List.of();
        claims = null;
        layout = null;
        // Sampling scratch belongs to the paid run's ResourceCache. A stale output
        // ticket must not discard that run's already completed probability draws.
    }
}
