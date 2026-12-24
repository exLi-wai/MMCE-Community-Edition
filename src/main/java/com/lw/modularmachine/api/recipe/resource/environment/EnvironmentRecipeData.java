package com.lw.modularmachine.api.recipe.resource.environment;

import com.mojang.serialization.MapCodec;

import java.util.List;

/** All rows must pass; different rows may match different hatches. */
public record EnvironmentRecipeData(List<EnvironmentRequirement> requirements) {

    public static final EnvironmentRecipeData NONE = new EnvironmentRecipeData(List.of());
    public static final MapCodec<EnvironmentRecipeData> CODEC = EnvironmentRequirement.CODEC.listOf()
            .optionalFieldOf("environment", List.of()).xmap(EnvironmentRecipeData::new, EnvironmentRecipeData::requirements);

    public EnvironmentRecipeData {
        requirements = List.copyOf(requirements);
    }
}
