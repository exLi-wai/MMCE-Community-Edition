package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceStartLeases;

/**
 * Internal main-thread lease bridge for resource participants in subpackages.
 * The caller must enlist the returned lease before writing, resolve it on every
 * exit and publish only after the enclosing transaction commits.
 */
public final class RecipeFluidLeases {

    private RecipeFluidLeases() {}

    public static ResourceStartLeases.FluidStartLease acquire(RecipeHatchSnapshot hatch) {
        return acquire(hatch, hatch.kind());
    }

    static ResourceStartLeases.FluidStartLease acquire(RecipeHatchSnapshot hatch, HatchKind expected) {
        if (expected != HatchKind.FLUID_INPUT && expected != HatchKind.FLUID_OUTPUT) {
            throw new IllegalArgumentException("Expected a fluid port");
        }
        if (hatch.patternInput()) {
            throw new IllegalArgumentException("Pattern fluids use their receipt transaction");
        }
        var resources = hatch.resources();
        if (hatch.kind() != expected || resources.kind() != expected) {
            throw new IllegalStateException("Stale fluid port role");
        }
        return resources.fluids().acquire(hatch.revision(), hatch.tankIndex());
    }
}
