package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;

import java.util.ArrayList;
import java.util.List;

/** Resolves symbolic tags once, from the staged reload snapshot. */
final class RecipeItemMatcherCompilation {

    private RecipeItemMatcherCompilation() {}

    static MachineRecipeDeclaration resolve(MachineRecipeDeclaration source, RecipeAdapterTags tags) {
        var groups = new IngredientArrayData(
                resolve(source.ingredientArrays().inputs(), tags),
                source.ingredientArrays().randomOutputs());
        var resources = resolveItemInputs(source.resources(), tags);
        return new MachineRecipeDeclaration(
                source.machineId(),
                source.priority(),
                source.duration(),
                resources,
                source.failureAction(),
                source.parallelized(),
                source.randomSeed(),
                source.selectors(),
                source.executionOptions(),
                source.scriptOptions(),
                groups,
                source.triggeredResources(),
                source.modifiers(),
                source.legacyFluidPerTick(),
                source.declaredSelectorFields());
    }

    private static RecipeResources resolveItemInputs(RecipeResources source, RecipeAdapterTags tags) {
        var entries = new ArrayList<RecipeResources.Entry<?>>(source.entries().size());
        for (var entry : source.entries()) {
            if (entry.type() == RecipeResourceDefinitions.ITEM) {
                var data = RecipeResourceDefinitions.ITEM.dataClass().cast(entry.data());
                entries.add(
                        new RecipeResources.Entry<>(
                                RecipeResourceDefinitions.ITEM,
                                new ItemRecipeData(resolveItems(data.inputs(), tags), data.outputs(), data.payments())));
            } else {
                entries.add(entry);
            }
        }
        return new RecipeResources(entries);
    }

    private static List<ItemAmount> resolveItems(List<ItemAmount> inputs, RecipeAdapterTags tags) {
        return inputs.stream().map(input -> {
            if (input.matcher().isEmpty()) {
                return input;
            }
            var matcher = input.matcher().orElseThrow().resolveTags(tags);
            if (matcher.candidates().isEmpty()) {
                throw new IllegalArgumentException("Item ingredient has no members in the staged tag snapshot");
            }
            return input.withInputMatcher(matcher, input.allocation());
        }).toList();
    }

    private static List<IngredientArrayData.Group> resolve(List<IngredientArrayData.Group> groups, RecipeAdapterTags tags) {
        return groups.stream().map(group -> new IngredientArrayData.Group(group.alternatives().stream().map(choice -> {
            if (choice.ingredient().isEmpty()) {
                return choice;
            }
            var matcher = choice.ingredient().orElseThrow().resolveTags(tags);
            if (matcher.candidates().isEmpty()) {
                throw new IllegalArgumentException("Item ingredient has no members in the staged tag snapshot");
            }
            return choice.withMatcher(matcher);
        }).toList(),
                group.chance(),
                group.parallelUnaffected(),
                group.selector(),
                group.optional(),
                group.tooltips(),
                group.recipeModifiers())).toList();
    }
}
