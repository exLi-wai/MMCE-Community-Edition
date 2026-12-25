package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;

import net.minecraft.resources.ResourceLocation;

public interface MeteorHatch {

    /** Weakly retained by the endpoint; the planner owns the callback lifetime. */
    void watchReadiness(Runnable observer);

    void unwatchReadiness(Runnable observer);

    /** True while this selected hatch remains the live physical endpoint. */
    default boolean current() {
        return true;
    }

    boolean available(ResourceLocation catalyst);

    RecipeResourceParticipant acquire(ResourceLocation catalyst);

    void publishLaunch();
}
