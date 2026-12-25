package com.lw.modularmachine.machine.recipe.search.index.energy;

import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Stable energy hatch presence conditions, independent of stored FE and transfer
 * limits. Hatch presence does not establish resource admission or payment.
 */
public final class EnergyRecipeIndex {

    private final RequiredInputIndex<RecipeSearchBinding.EnergyPort> inputs;

    public EnergyRecipeIndex(List<String> recipeIds, Function<String, List<RecipeSearchBinding.EnergyPort>> boundHatches) {
        this.inputs = RequiredInputIndex.grouped(
                recipeIds.stream()
                        .map(
                                recipeId -> new RequiredInputIndex.RecipeInputGroups<>(
                                        recipeId,
                                        boundHatches.apply(recipeId).stream().map(List::of).toList()))
                        .toList());
    }

    public EnergyRecipeIndex(List<String> recipeIds, Map<String, List<List<RecipeSearchBinding.EnergyPort>>> boundClauses) {
        this.inputs = RequiredInputIndex.grouped(
                recipeIds.stream()
                        .map(
                                recipeId -> new RequiredInputIndex.RecipeInputGroups<>(
                                        recipeId,
                                        boundClauses.getOrDefault(recipeId, List.of()).stream().map(List::copyOf).toList()))
                        .toList());
    }

    public static EnergyRecipeIndex withBoundClauses(List<String> recipeIds, Function<String, List<List<RecipeSearchBinding.EnergyPort>>> boundClauses) {
        var map = new Object2ObjectOpenHashMap<String, List<List<RecipeSearchBinding.EnergyPort>>>(recipeIds.size());
        recipeIds.forEach(id -> map.put(id, boundClauses.apply(id)));
        return new EnergyRecipeIndex(recipeIds, map);
    }

    public RequiredInputIndex<RecipeSearchBinding.EnergyPort> inputs() {
        return inputs;
    }
}
