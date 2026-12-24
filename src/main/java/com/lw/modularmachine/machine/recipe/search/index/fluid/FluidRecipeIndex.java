package com.lw.modularmachine.machine.recipe.search.index.fluid;

import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.material.Fluid;

import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Internal necessary-type filter; exact components and quantities are checked
 * later.
 */
public final class FluidRecipeIndex {

    private final RequiredInputIndex<Key> inputs;

    public FluidRecipeIndex(List<String> recipeIds, Function<String, List<FluidRequirement>> inputs, Function<String, RecipeSelectors> selectors) {
        this(recipeIds, inputs, selectors, ignored -> List.of());
    }

    public FluidRecipeIndex(List<String> recipeIds, Function<String, List<FluidRequirement>> inputs, Function<String, RecipeSelectors> selectors, Function<String, List<RecipeSearchBinding.FluidGroup>> boundGroups) {
        this(recipeIds, inputs, selectors, boundGroups, ignored -> List.of());
    }

    private FluidRecipeIndex(List<String> recipeIds, Function<String, List<FluidRequirement>> inputs, Function<String, RecipeSelectors> selectors, Function<String, List<RecipeSearchBinding.FluidGroup>> boundGroups, Function<String, List<List<RecipeSearchBinding.FluidGroup>>> boundClauses) {
        var requirements = new ArrayList<RequiredInputIndex.RecipeInputGroups<Key>>(recipeIds.size());
        for (var recipeId : recipeIds) {
            var conditions = new ArrayList<List<Key>>();
            String defaultSelector = selectors.apply(recipeId).fluidInput();
            for (var input : inputs.apply(recipeId)) {
                conditions.add(List.of(new Key(input.stack().getFluid(), input.selector(defaultSelector))));
            }
            for (var group : boundGroups.apply(recipeId)) {
                conditions.add(
                        group.alternatives().stream().map(
                                id -> BuiltInRegistries.FLUID.getOptional(id).map(fluid -> new Key(fluid, group.selector()))
                                        .orElseThrow(() -> new IllegalArgumentException("Unknown fluid in recipe search binding: " + id)))
                                .distinct().toList());
            }
            for (var clause : boundClauses.apply(recipeId)) {
                var alternatives = new ObjectLinkedOpenHashSet<Key>();
                for (var group : clause) {
                    group.alternatives().stream()
                            .map(
                                    id -> BuiltInRegistries.FLUID.getOptional(id).map(fluid -> new Key(fluid, group.selector()))
                                            .orElseThrow(() -> new IllegalArgumentException("Unknown fluid in recipe search binding: " + id)))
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

    public static FluidRecipeIndex withBoundClauses(List<String> recipeIds, Function<String, List<FluidRequirement>> inputs, Function<String, RecipeSelectors> selectors, Function<String, List<List<RecipeSearchBinding.FluidGroup>>> boundClauses) {
        return new FluidRecipeIndex(recipeIds, inputs, selectors, ignored -> List.of(), boundClauses);
    }

    public RequiredInputIndex<Key> inputs() {
        return inputs;
    }

    public record Key(Fluid fluid, String selector) {

        public Key {
            Objects.requireNonNull(fluid, "fluid");
            ResourceSelector.require(selector);
        }

        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof Key key && fluid == key.fluid && selector.equals(key.selector);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(fluid) + selector.hashCode();
        }
    }
}
