package com.lw.modularmachine.machine.recipe.execution;

/**
 * Shared result of a factory single or paid-batch resource tick; order is
 * unchanged.
 */
public enum FactoryRunResourceResult {

    ADVANCED,
    WAITING_ENERGY,
    WAITING_FLUID,
    WAITING_CHEMICAL,
    WAITING_UPGRADE,
    UPGRADE_ERROR,
    STALE,
    UPGRADE_PENDING,
    MISSING_ENERGY_INPUT,
    MISSING_ENERGY_OUTPUT,
    OUTPUT_BLOCKED,
    MISSING_FLUID_INPUT,
    MISSING_CHEMICAL_INPUT,
    WAITING_RESOURCE,
    MISSING_RESOURCE_INPUT,
    RESOURCE_PLANNING;

    static FactoryRunResourceResult from(RecipeTickResources.Status status) {
        return switch (status) {
            case PENDING -> RESOURCE_PLANNING;
            case STALE -> STALE;
            case ENERGY_UNAVAILABLE, WAITING_ENERGY -> WAITING_ENERGY;
            case MISSING_FLUID_OUTPUT, MISSING_CHEMICAL_OUTPUT, OUTPUT_BLOCKED -> OUTPUT_BLOCKED;
            case MISSING_ENERGY_INPUT -> MISSING_ENERGY_INPUT;
            case MISSING_ENERGY_OUTPUT -> MISSING_ENERGY_OUTPUT;
            case MISSING_FLUID_INPUT -> MISSING_FLUID_INPUT;
            case MISSING_CHEMICAL_INPUT -> MISSING_CHEMICAL_INPUT;
            case MISSING_RESOURCE_INPUT -> MISSING_RESOURCE_INPUT;
            case WAITING_FLUID -> WAITING_FLUID;
            case WAITING_CHEMICAL -> WAITING_CHEMICAL;
            case WAITING_RESOURCE -> WAITING_RESOURCE;
            case READY -> throw new IllegalArgumentException("Prepared tick needs a commit decision");
        };
    }
}
