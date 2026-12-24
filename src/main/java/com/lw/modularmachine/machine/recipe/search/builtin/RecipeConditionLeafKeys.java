package com.lw.modularmachine.machine.recipe.search.builtin;

import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.index.fluid.FluidRecipeIndex;

import net.minecraft.core.registries.BuiltInRegistries;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Internal built-in recipe search implementation. Catalog compilation of
 * bounded typed alternatives, without consulting live resources.
 */
public final class RecipeConditionLeafKeys {

    private RecipeConditionLeafKeys() {}

    public static Map<RecipeSearchCondition, List<FluidRecipeIndex.Key>> fluids(List<RecipeSearchCondition> conditions) {
        return compile(conditions, condition -> {
            if (!(condition instanceof RecipeSearchCondition.Fluid leaf)) {
                return null;
            }
            var keys = new ArrayList<FluidRecipeIndex.Key>();
            for (var id : leaf.requirement().alternatives()) {
                var fluid = BuiltInRegistries.FLUID.getOptional(id);
                if (fluid.isEmpty()) {
                    return null;
                }
                keys.add(new FluidRecipeIndex.Key(fluid.orElseThrow(), leaf.requirement().selector()));
            }
            return keys;
        });
    }

    public static Map<RecipeSearchCondition, List<ChemicalResourceKey>> chemicals(List<RecipeSearchCondition> conditions) {
        return compile(
                conditions,
                condition -> condition instanceof RecipeSearchCondition.Chemical leaf ? leaf.requirement().alternatives()
                        .stream().map(id -> new ChemicalResourceKey(id, leaf.requirement().selector())).toList() : null);
    }

    public static Map<RecipeSearchCondition, List<RecipeSearchBinding.EnergyPort>> energy(List<RecipeSearchCondition> conditions) {
        return compile(
                conditions,
                condition -> condition instanceof RecipeSearchCondition.EnergyPort leaf ? List.of(leaf.requirement()) : null);
    }

    private static <K> Map<RecipeSearchCondition, List<K>> compile(List<RecipeSearchCondition> conditions, Function<RecipeSearchCondition, List<K>> resolve) {
        var result = new IdentityHashMap<RecipeSearchCondition, List<K>>();
        for (var condition : conditions) {
            var keys = resolve.apply(condition);
            if (keys != null) {
                result.put(condition, List.copyOf(keys));
            }
        }
        return Collections.unmodifiableMap(result);
    }
}
