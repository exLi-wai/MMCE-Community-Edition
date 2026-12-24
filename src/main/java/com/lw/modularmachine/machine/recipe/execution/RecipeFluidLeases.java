package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.ResourceStartLeases;

/**
 * Internal main-thread lease bridge for resource participants in subpackages.
 * The caller must enlist the returned lease before writing, resolve it on every
 * exit and publish only after the enclosing transaction commits.
 */
public final class RecipeFluidLeases {

    private RecipeFluidLeases() {}

    public static ResourceStartLeases.FluidStartLease acquire(RecipePortSnapshot port) {
        return acquire(port, port.kind());
    }

    static ResourceStartLeases.FluidStartLease acquire(RecipePortSnapshot port, PortKind expected) {
        if (expected != PortKind.FLUID_INPUT && expected != PortKind.FLUID_OUTPUT) {
            throw new IllegalArgumentException("Expected a fluid port");
        }
        if (port.patternInput()) {
            throw new IllegalArgumentException("Pattern fluids use their receipt transaction");
        }
        var resources = port.identity().resources();
        if (port.kind() != expected || resources.kind() != expected) {
            throw new IllegalStateException("Stale fluid port role");
        }
        return resources.fluids().acquire(port.revision(), port.tankIndex());
    }
}
