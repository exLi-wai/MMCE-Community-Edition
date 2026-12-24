package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.recipe.execution.ChemicalTransactions;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeOutputClaims;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.search.ChemicalOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

import java.util.List;
import java.util.function.Supplier;

/** Physical Chemical rules adapted into the shared execution stages. */
public final class ChemicalResourceExecution {

    private ChemicalResourceExecution() {}

    public static RecipeResourceExecution.Validation<ChemicalRecipeData> validation() {
        return (data, registries) -> {
            if (!ChemicalPlatform.available()) {
                throw new IllegalArgumentException("Chemical recipes require the Mekanism integration");
            }
            for (var rows : List.of(data.inputs(), data.outputs(), data.perTick(), data.perTickOutputs())) {
                for (var requirement : rows) {
                    if (!ChemicalPlatform.contains(requirement.chemical())) {
                        throw new IllegalArgumentException("Unknown chemical " + requirement.chemical());
                    }
                }
            }
        };
    }

    public static RecipeResourceExecution.PlannedStart<ChemicalRecipeData> start() {
        return new RecipeResourceExecution.PlannedStart<>() {

            @Override
            public RecipeResourceExecution.Preparation prepare(RecipeExecutionTicket ticket, List<ChemicalRecipeData> data) {
                return new ChemicalInputPlanning(
                        ticket,
                        data.stream().map(value -> new RecipeResourceExecution.Input<>(ticket, value, 1)).toList());
            }

            @Override
            public RecipeResourceExecution.Preparation preparePaid(RecipeExecutionTicket ticket, List<RecipeResourceExecution.Input<ChemicalRecipeData>> inputs) {
                return new ChemicalInputPlanning(ticket, inputs);
            }
        };
    }

    public static RecipeResourceExecution.Admission<ChemicalRecipeData> admission() {
        return input -> new ChemicalAdmissionPlanning(
                input.data(),
                input.instances(),
                new ChemicalOutputLayout(input.ticket()));
    }

    /**
     * Internal built-in input admission; paid startup retains its separately frozen
     * amounts.
     */
    public static RecipeResourcePlanning admissionInputs(Supplier<RecipeExecutionTicket> fresh, ChemicalRecipeData data, int instances) {
        return new ChemicalAdmissionInputPlanning(fresh, data, instances);
    }

    public static RecipeResourceExecution.Freeze<ChemicalRecipeData> freeze() {
        return (data, instances) -> new ChemicalRecipeData(
                ChemicalTransactions.scaled(data.inputs(), instances),
                ChemicalTransactions.scaled(data.outputs(), instances),
                ChemicalTransactions.scaled(data.perTick(), instances),
                ChemicalTransactions.scaled(data.perTickOutputs(), instances));
    }

    /**
     * Internal native freeze; the borrowed definition is private to its unpaid
     * owner.
     */
    public static RecipeResourceExecution.DefinitionFreeze beginFreezeDefinition(CompoundTag definition, int instances, HolderLookup.Provider registries) {
        return new ChemicalDefinitionFreeze(definition, instances, registries);
    }

    public static RecipeResourceExecution.Tick<ChemicalRecipeData> tick() {
        return new RecipeResourceExecution.Tick<>() {

            @Override
            public boolean required(ChemicalRecipeData data) {
                return !data.perTick().isEmpty() || !data.perTickOutputs().isEmpty();
            }

            @Override
            public RecipeResourceExecution.TickResult prepare(StructureService.StructureSubject owner, List<RecipeResourceExecution.Run<ChemicalRecipeData>> runs) {
                var captured = RecipeExecutionTicket.captureChemicalIo(owner).orElse(null);
                if (captured == null) {
                    return RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.STALE);
                }
                return TickOutputWork.forOwner(owner).prepare(
                        captured.level().getGameTime(),
                        ChemicalTickPlanning.class,
                        RecipeResourceDefinitions.CHEMICAL,
                        runs.getFirst().run().runId(),
                        previous -> previous.rebind(captured, runs),
                        () -> new ChemicalTickPlanning(captured, runs));
            }
        };
    }

    public static RecipeResourceExecution.Finish<ChemicalRecipeData> finish() {
        return ChemicalFinishPlanning::new;
    }

    /**
     * Merge actual chemical and selector keys across paid runs.
     */
    public static List<RecipeCandidate.Output<ChemicalResourceKey>> outputClaims(List<List<ChemicalRequirement>> outputs) {
        var totals = new RecipeOutputClaims<ChemicalResourceKey>();
        for (var rows : outputs) {
            for (var output : rows) {
                totals.add(
                        new ChemicalResourceKey(output.chemical(), output.selector()),
                        output.amount(),
                        output.ignoreOutputCheck());
            }
        }

        return totals.claims();
    }
}
