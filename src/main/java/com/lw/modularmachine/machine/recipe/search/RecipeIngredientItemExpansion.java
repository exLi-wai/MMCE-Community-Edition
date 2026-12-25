package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution.Selection;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemPreparation;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Captures real component prototypes once, under the same search work budget.
 */
final class RecipeIngredientItemExpansion {

    private record PhysicalSlot(Object storage, int slot) {}

    private final RecipeExecutionTicket ticket;
    private final List<IngredientArrayData.Group> declarations;
    private final MachineRecipe source;
    private final List<Integer> ordinaryRows;
    private final Map<String, LinkedHashMap<ItemResourceKey, ItemStack>> inventory = new HashMap<>();
    private final HashSet<PhysicalSlot> captured = new HashSet<>();
    private final List<List<Selection>> groups = new ArrayList<>();
    private boolean inventoryReady;
    private boolean complete;
    private int hatchIndex, slotIndex, groupIndex, choiceIndex;
    private Iterator<ItemStack> prototypes;
    private List<ItemStack> currentStacks;

    RecipeIngredientItemExpansion(RecipeExecutionTicket ticket, MachineRecipe source) {
        this.ticket = ticket;
        this.source = source;
        declarations = source.ingredientArrays().inputs();
        ordinaryRows = RecipeItemPreparation.symbolicInputModifierRows(source);
        inventoryReady = ordinaryRows.isEmpty() && declarations.stream().flatMap(value -> value.alternatives().stream())
                .noneMatch(this::requiresPrototype);
        declarations.forEach(ignored -> groups.add(new ArrayList<>()));
        ordinaryRows.forEach(ignored -> groups.add(new ArrayList<>()));
    }

    int advance(int budget) {
        int workUsed = 0;
        while (!complete && workUsed < budget) {
            workUsed++;
            if (!inventoryReady) {
                captureSlot();
            } else {
                expandChoice();
            }
        }

        return workUsed;
    }

    boolean complete() {
        return complete;
    }

    int alternativeCount(int index) {
        return groups.get(index).size();
    }

    int dimensions() {
        return groups.size();
    }

    boolean optional(int index) {
        return index < declarations.size() && declarations.get(index).optional();
    }

    List<Selection> selected(int[] indices) {
        var selected = new ArrayList<Selection>(declarations.size());
        for (int index = 0; index < declarations.size(); index++) {
            selected.add(indices[index] == -1 ? new Selection(-1, Optional.empty()) : groups.get(index).get(indices[index]));
        }

        return List.copyOf(selected);
    }

    Map<Integer, ItemStack> ordinarySelections(int[] indices) {
        var selected = new LinkedHashMap<Integer, ItemStack>();
        for (int index = 0; index < ordinaryRows.size(); index++) {
            int dimension = declarations.size() + index;
            selected.put(ordinaryRows.get(index), groups.get(dimension).get(indices[dimension]).actualItem().orElseThrow());
        }

        return Map.copyOf(selected);
    }

    private void captureSlot() {
        if (hatchIndex == ticket.hatches().size()) {
            inventoryReady = true;
            return;
        }
        var current = ticket.hatches().get(hatchIndex);
        if (current.kind() != HatchKind.ITEM_INPUT) {
            hatchIndex++;
            return;
        }
        if (currentStacks == null) {
            currentStacks = current.items();
        }
        if (slotIndex == currentStacks.size()) {
            hatchIndex++;
            slotIndex = 0;
            currentStacks = null;
            return;
        }
        int index = slotIndex++;
        if (!captured.add(new PhysicalSlot(current.physicalIdentity(), index))) {
            return;
        }
        var stack = currentStacks.get(index);
        if (stack.isEmpty()) {
            return;
        }
        var prototype = stack.copyWithCount(1);
        inventory.computeIfAbsent(current.selector(), ignored -> new LinkedHashMap<>())
                .putIfAbsent(ItemResourceKey.of(prototype, ticket.level().registryAccess()), prototype);
    }

    private void expandChoice() {
        if (groupIndex == groups.size()) {
            complete = true;
            return;
        }
        if (groupIndex >= declarations.size()) {
            expandOrdinaryRow();
            return;
        }
        var declaration = declarations.get(groupIndex);
        if (choiceIndex == declaration.alternatives().size()) {
            groupIndex++;
            choiceIndex = 0;
            return;
        }
        var candidate = declaration.alternatives().get(choiceIndex);
        if (!requiresPrototype(candidate)) {
            groups.get(groupIndex).add(new Selection(choiceIndex++, Optional.empty()));
            return;
        }
        if (prototypes == null) {
            var found = inventory.get(declaration.selector());
            prototypes = found == null ? Collections.emptyIterator() : found.values().iterator();
        }
        if (!prototypes.hasNext()) {
            // Item-only choices can only resolve against a real component prototype.
            choiceIndex++;
            prototypes = null;
            return;
        }
        var prototype = prototypes.next();
        if (candidate.itemMatcher().matches(prototype)) {
            groups.get(groupIndex).add(new Selection(choiceIndex, Optional.of(prototype)));
        }
    }

    private void expandOrdinaryRow() {
        var input = source.inputs().get(ordinaryRows.get(groupIndex - declarations.size()));
        input.allocation().effective(true);
        if (prototypes == null) {
            var found = inventory.get(input.selector());
            prototypes = found == null ? Collections.emptyIterator() : found.values().iterator();
        }
        if (!prototypes.hasNext()) {
            groupIndex++;
            prototypes = null;
            return;
        }
        var prototype = prototypes.next();
        boolean matches = input.matcher().map(matcher -> matcher.matches(prototype))
                .orElseGet(() -> prototype.is(input.ingredientStack().getItem()));
        if (matches) {
            groups.get(groupIndex).add(new Selection(0, Optional.of(prototype)));
        }
    }

    private boolean requiresPrototype(IngredientArrayData.Choice choice) {
        return choice.resource().equals("item") && choice.allocation().effective(choice.checker().isPresent() || !choice.modifiers().isEmpty()) == ItemAllocationMode.SINGLE_KEY;
    }
}
