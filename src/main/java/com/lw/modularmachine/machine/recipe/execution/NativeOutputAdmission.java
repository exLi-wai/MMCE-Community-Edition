package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningAdapter;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;

import net.neoforged.neoforge.fluids.FluidStack;

import java.util.HashSet;

/** Exact item and tank layouts shared by parallel probes and the final unpaid check. */
final class NativeOutputAdmission {

    private final RecipeExecutionTicket ticket;
    private final MachineRecipe definition;
    private final RecipeCandidate<ItemResourceKey> candidate;
    private final boolean aggregate;
    private ItemOutputLayout items;
    private FluidOutputLayout fluids;
    private ItemOutputLayout.Planning itemPlan;
    private FluidOutputLayout.Planning fluidPlan;

    NativeOutputAdmission(RecipeExecutionTicket ticket, MachineRecipe definition, RecipeCandidate<ItemResourceKey> recipe, boolean aggregate) {
        this.ticket = ticket;
        this.definition = definition;
        this.aggregate = aggregate;
        candidate = RecipeItemPreparation.inputCandidate(recipe, definition);
    }

    RecipeResourcePlanning prepareItems(int instances) {
        var claims = candidate.outputs().stream()
                .filter(output -> !output.ignoreOutputCheck())
                .map(output -> new RecipeCandidate.Output<>(
                        output.key(), amount(output.count(), output.parallelUnaffected(), instances), false, false))
                .toList();
        if (claims.isEmpty()) {
            return ResourcePlanningSequence.ready();
        }
        if (items == null) {
            var keys = new HashSet<ItemResourceKey>();
            claims.forEach(output -> keys.add(output.key()));
            items = new ItemOutputLayout(ticket, keys);
        }
        itemPlan = items.plan(RecipeCandidate.outputOnly(candidate.id() + "/output_admission", claims));
        return new ResourcePlanningAdapter<>(itemPlan::status, itemPlan::advance);
    }

    RecipeResourcePlanning prepareFluids(int instances) {
        var registries = ticket.level().registryAccess();
        var claims = definition.fluidOutputRequirements().stream()
                .filter(output -> output.chance() == 1 && !output.ignoreOutputCheck())
                .map(requirement -> new RecipeCandidate.Output<>(
                        new FluidResourceKey(requirement.stack(), registries)
                                .withSelector(requirement.selector(definition.selectors().fluidOutput())),
                        amount(requirement.stack().getAmount(), requirement.parallelUnaffected(), instances), false, false))
                .toList();
        if (claims.isEmpty()) {
            return ResourcePlanningSequence.ready();
        }
        if (fluids == null) {
            fluids = new FluidOutputLayout(ticket, registries);
        }
        fluidPlan = fluids.planClaims(claims);
        return new ResourcePlanningAdapter<>(fluidPlan::status, fluidPlan::advance);
    }

    private long amount(long count, boolean unaffected, int instances) {
        return unaffected && aggregate ? count : Math.multiplyExact(count, instances);
    }

    /** Refresh already checked the physical addresses. Recheck only the selected insertions. */
    boolean targetsCurrent(RecipeExecutionTicket fresh) {
        if (ticket == fresh) {
            return true;
        }
        for (var hatch : fresh.hatches()) {
            if (itemPlan != null && hatch.kind() == HatchKind.ITEM_OUTPUT && !itemPlan.fits(hatch)) {
                return false;
            }
            if (fluidPlan != null && hatch.kind() == HatchKind.FLUID_OUTPUT) {
                var addition = fluidPlan.additions().get(hatch.partId());
                if (addition != null && !fits(hatch, addition)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean fits(RecipeHatchSnapshot hatch, FluidOutputLayout.Addition addition) {
        var stored = hatch.fluid();
        return hatch.selector().equals(addition.key().selector()) && addition.amount() <= hatch.capacity() - stored.getAmount() && (stored.isEmpty() || FluidStack.isSameFluidSameComponents(stored, addition.stack()));
    }
}
