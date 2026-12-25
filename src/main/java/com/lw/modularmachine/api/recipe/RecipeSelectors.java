package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * Default hatch groups for fluid rows and hatch groups for energy phases.
 */
public record RecipeSelectors(
                              String fluidInput,
                              String fluidOutput,
                              String energyInput,
                              String fluidPerTick,
                              String energyOutput) {

    public static final RecipeSelectors NONE = new RecipeSelectors("", "", "", "", "");

    public RecipeSelectors(String fluidInput, String fluidOutput, String energyInput, String fluidPerTick) {
        this(fluidInput, fluidOutput, energyInput, fluidPerTick, "");
    }
    public static final Codec<RecipeSelectors> CODEC = RecordCodecBuilder.create(
            instance -> instance
                    .group(
                            Codec.STRING.optionalFieldOf("fluid_input", "").forGetter(RecipeSelectors::fluidInput),
                            Codec.STRING.optionalFieldOf("fluid_output", "").forGetter(RecipeSelectors::fluidOutput),
                            Codec.STRING.optionalFieldOf("energy_input", "").forGetter(RecipeSelectors::energyInput),
                            Codec.STRING.optionalFieldOf("fluid_per_tick", "").forGetter(RecipeSelectors::fluidPerTick),
                            Codec.STRING.optionalFieldOf("energy_output", "").forGetter(RecipeSelectors::energyOutput))
                    .apply(instance, RecipeSelectors::new));

    public RecipeSelectors {
        ResourceSelector.require(fluidInput);
        ResourceSelector.require(fluidOutput);
        ResourceSelector.require(energyInput);
        ResourceSelector.require(fluidPerTick);
        ResourceSelector.require(energyOutput);
    }
}
