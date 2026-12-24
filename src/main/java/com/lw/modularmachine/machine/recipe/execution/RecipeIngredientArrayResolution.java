package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Replaces selected groups with exact rows while retaining the recipe identity.
 */
public final class RecipeIngredientArrayResolution {

    public record Selection(int choice, Optional<ItemStack> actualItem) {

        public Selection {
            actualItem = actualItem.map(ItemStack::copy);
        }

        @Override
        public Optional<ItemStack> actualItem() {
            return actualItem.map(ItemStack::copy);
        }
    }

    private RecipeIngredientArrayResolution() {}

    public static List<RecipeModifier> selectedRules(IngredientArrayData data, int[] selected) {
        if (data.inputs().size() != selected.length) {
            throw new IllegalArgumentException("Ingredient selection differs from the declared group count");
        }
        var rules = new ArrayList<RecipeModifier>();
        for (int index = 0; index < selected.length; index++) {
            var group = data.inputs().get(index);
            if (selected[index] < -1 || selected[index] >= group.alternatives().size() || selected[index] == -1 && !group.optional()) {
                throw new IllegalArgumentException("Ingredient selection refers to a missing alternative");
            }
            if (selected[index] >= 0) {
                rules.addAll(group.recipeModifiers());
            }
        }

        return List.copyOf(rules);
    }

    public static MachineRecipe resolve(MachineRecipe source, List<Selection> selected, HolderLookup.Provider registries) {
        return resolve(source, selected, Map.of(), registries);
    }

    public static MachineRecipe resolve(MachineRecipe source, List<Selection> selected, Map<Integer, ItemStack> ordinaryItems, HolderLookup.Provider registries) {
        var groups = source.ingredientArrays().inputs();
        if (selected.size() != groups.size()) {
            throw new IllegalArgumentException("Ingredient selection differs from the declared group count");
        }
        var inputs = new ArrayList<>(source.inputs());
        var fluids = new ArrayList<>(source.fluidInputRequirements());
        var chemicals = new ArrayList<>(source.chemicals().inputs());
        var symbolicRows = Set.copyOf(RecipeItemPreparation.symbolicInputModifierRows(source));
        for (var selection : ordinaryItems.entrySet()) {
            int index = selection.getKey();
            if (!symbolicRows.contains(index)) {
                throw new IllegalArgumentException("Selected ordinary item has no symbolic prototype modifier");
            }
            var input = source.inputs().get(index);
            var actual = selection.getValue();
            boolean matches = input.matcher().map(matcher -> matcher.matches(actual))
                    .orElseGet(() -> actual.is(input.ingredientStack().getItem()));
            if (actual.isEmpty() || !matches) {
                throw new IllegalArgumentException("Selected ordinary item differs from its declared matcher");
            }
            inputs.set(
                    index,
                    new ItemAmount(
                            actual.copyWithCount(1),
                            input.amount(),
                            input.chance(),
                            input.selector(),
                            "exact",
                            input.previewStack(),
                            input.parallelUnaffected(),
                            input.minAmount(),
                            input.maxAmount(),
                            false).withAllocation(input.allocation().effective(true)).capture(registries));
        }
        var callbacks = new ArrayList<>(source.scriptOptions().itemCallbacks());
        for (int groupIndex = 0; groupIndex < selected.size(); groupIndex++) {
            var group = groups.get(groupIndex);
            var selection = selected.get(groupIndex);
            int choiceIndex = selection.choice();
            if (choiceIndex == -1 && group.optional()) {
                continue;
            }
            if (choiceIndex < 0 || choiceIndex >= group.alternatives().size()) {
                throw new IllegalArgumentException("Ingredient selection refers to a missing alternative");
            }
            var choice = group.alternatives().get(choiceIndex);
            double chance = RecipeModifiers.selectedChance(group.chance(), choice.chance());
            switch (choice.resource()) {
                case "item" -> {
                    boolean hasCallbacks = choice.checker().isPresent() || !choice.modifiers().isEmpty();
                    if (hasCallbacks) {
                        callbacks.add(
                                new RecipeScriptOptions.ItemCallbacks(
                                        RecipeModifier.Io.INPUT,
                                        inputs.size(),
                                        choice.checker(),
                                        choice.modifiers()));
                    }
                    var row = selection.actualItem().isPresent() ? new ItemAmount(
                            itemPrototype(choice, selection),
                            choice.amount(),
                            chance,
                            group.selector(),
                            "exact",
                            ItemStack.EMPTY,
                            group.parallelUnaffected(),
                            0,
                            0,
                            false) :
                            new ItemAmount(choice.itemMatcher(), choice.amount(), chance, group.selector())
                                    .withParallelUnaffected(group.parallelUnaffected())
                                    .withAllocation(choice.allocation().effective(hasCallbacks));
                    if (choice.minAmount() != choice.maxAmount()) {
                        row = row.withAmountsAndChance(choice.amount(), chance, choice.minAmount(), choice.maxAmount());
                    }
                    inputs.add(row.capture(registries));
                }
                case "fluid" -> fluids.add(
                        new FluidRequirement(
                                choice.fluid().orElseThrow().copyWithAmount(Math.toIntExact(choice.amount())),
                                chance,
                                group.parallelUnaffected(),
                                group.selector()).capture(registries));
                case "chemical" -> chemicals
                        .add(new ChemicalRequirement(choice.chemical().orElseThrow(), choice.amount(), group.selector(), chance));
                default -> throw new IllegalArgumentException("Unknown ingredient group resource");
            }
        }
        return source.withPreparedInputs(inputs, fluids, chemicals, callbacks);
    }

    private static ItemStack itemPrototype(IngredientArrayData.Choice choice, Selection selection) {
        var actual = selection.actualItem().orElseThrow();
        if (!choice.itemMatcher().matches(actual)) {
            throw new IllegalArgumentException("Captured ingredient differs from its declared item");
        }
        return actual.copyWithCount(1);
    }

    /**
     * Captures the exact complete input slices, including zero-chance candidates.
     */
    public static Optional<List<RecipeItemCallbackService.InputItem>> checkerSlices(MachineRecipe recipe, RecipeExecutionTicket ticket, int instances) {
        if (instances < 1) {
            throw new IllegalArgumentException("Invalid ingredient checker instance count");
        }
        var allocation = RecipeItemInputAllocation
                .capture(recipe, ticket, instances, ticket.owner() instanceof MachineControllerBlockEntity);
        return allocation.flatMap(value -> checkerSlices(recipe, ticket, instances, value));
    }

    public static Optional<List<RecipeItemCallbackService.InputItem>> checkerSlices(MachineRecipe recipe, RecipeExecutionTicket ticket, int instances, RecipeItemInputAllocation allocation) {
        if (!allocation.matchesInstances(instances)) {
            return Optional.empty();
        }
        var result = new ArrayList<RecipeItemCallbackService.InputItem>();
        allocation.appendCheckerSlices(result);
        if (recipe.itemPayments().isEmpty()) {
            return Optional.of(List.copyOf(result));
        }

        var tools = RecipeItemPayments
                .toolSlices(ticket, recipe, instances, ticket.owner() instanceof MachineControllerBlockEntity, allocation);
        if (tools.isEmpty()) {
            return Optional.empty();
        }
        result.addAll(tools.orElseThrow());
        return Optional.of(List.copyOf(result));
    }
}
