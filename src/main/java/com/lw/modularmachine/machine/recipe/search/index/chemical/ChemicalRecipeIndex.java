package com.lw.modularmachine.machine.recipe.search.index.chemical;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;

import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Necessary chemical identity and selector anchors for startup inputs.
 * Quantities and shared physical tanks still require exact checking; per-tick
 * fees and outputs must not be supplied as startup requirements.
 */
public final class ChemicalRecipeIndex {

    private final RequiredInputIndex<ChemicalResourceKey> inputs;

    public ChemicalRecipeIndex(List<String> recipeIds, Map<String, List<ChemicalRequirement>> inputs) {
        this(recipeIds, inputs, ignored -> List.of());
    }

    public ChemicalRecipeIndex(List<String> recipeIds, Map<String, List<ChemicalRequirement>> inputs, Function<String, List<RecipeSearchBinding.ChemicalGroup>> boundGroups) {
        this(recipeIds, inputs, boundGroups, ignored -> List.of());
    }

    private ChemicalRecipeIndex(List<String> recipeIds, Map<String, List<ChemicalRequirement>> inputs, Function<String, List<RecipeSearchBinding.ChemicalGroup>> boundGroups, Function<String, List<List<RecipeSearchBinding.ChemicalGroup>>> boundClauses) {
        var requirements = new ArrayList<RequiredInputIndex.RecipeInputGroups<ChemicalResourceKey>>(recipeIds.size());
        for (var recipeId : recipeIds) {
            var conditions = new ArrayList<List<ChemicalResourceKey>>();
            // Native admission still requires every declared row before frozen chance
            // sampling.
            for (var input : inputs.getOrDefault(recipeId, List.of())) {
                conditions.add(List.of(new ChemicalResourceKey(input.chemical(), input.selector())));
            }
            for (var group : boundGroups.apply(recipeId)) {
                conditions.add(
                        group.alternatives().stream().map(id -> new ChemicalResourceKey(id, group.selector())).distinct().toList());
            }
            for (var clause : boundClauses.apply(recipeId)) {
                var alternatives = new ObjectLinkedOpenHashSet<ChemicalResourceKey>();
                for (var group : clause) {
                    group.alternatives().stream().map(id -> new ChemicalResourceKey(id, group.selector()))
                            .forEach(alternatives::add);
                }
                if (!alternatives.isEmpty()) {
                    conditions.add(List.copyOf(alternatives));
                }
            }
            requirements.add(new RequiredInputIndex.RecipeInputGroups<>(recipeId, conditions));
        }
        this.inputs = RequiredInputIndex.grouped(requirements);
    }

    public static ChemicalRecipeIndex withBoundClauses(List<String> recipeIds, Map<String, List<ChemicalRequirement>> inputs, Function<String, List<List<RecipeSearchBinding.ChemicalGroup>>> boundClauses) {
        return new ChemicalRecipeIndex(recipeIds, inputs, ignored -> List.of(), boundClauses);
    }

    public RequiredInputIndex<ChemicalResourceKey> inputs() {
        return inputs;
    }
}
