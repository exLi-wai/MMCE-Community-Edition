package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;

import java.util.List;
import java.util.Objects;

/**
 * Unpaid, detached startup values captured by the same freeze as their run.
 * These values grant no resource or owner write authority.
 */
public record PreparedRecipeStart(
                                  FrozenRecipeRun run,
                                  RecipeResources startupResources,
                                  List<FluidRequirement> fluidInputClaims) {

    public PreparedRecipeStart {
        Objects.requireNonNull(run, "run");
        Objects.requireNonNull(startupResources, "startupResources");
        fluidInputClaims = List.copyOf(fluidInputClaims);
    }

    /** The final commit tick does not change the frozen seed or startup demands. */
    PreparedRecipeStart atStartTick(long tick) {
        return new PreparedRecipeStart(run.atStartTick(tick), startupResources, fluidInputClaims);
    }
}
