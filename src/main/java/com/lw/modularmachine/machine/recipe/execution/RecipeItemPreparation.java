package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.controller.ControllerOwnership;
import com.lw.modularmachine.api.controller.ControllerOwnershipApi;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService.InputCheck;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/** Internal full-demand input inspection before any physical resource lease. */
public final class RecipeItemPreparation {

    public static boolean transformsOutputs(MachineRecipe recipe) {
        return recipe != null && (!recipe.ingredientArrays().randomOutputs().isEmpty() || recipe.scriptOptions().itemCallbacks().stream()
                .anyMatch(binding -> binding.io() == RecipeModifier.Io.OUTPUT && !binding.modifiers().isEmpty()));
    }

    /**
     * Original output prototypes must not reject an input candidate before its
     * modifier runs.
     */
    public static RecipeCandidate<ItemResourceKey> inputCandidate(RecipeCandidate<ItemResourceKey> candidate, MachineRecipe recipe) {
        return transformsOutputs(recipe) ? new RecipeCandidate<>(
                candidate.id(),
                candidate.priority(),
                candidate.inputs(),
                List.of()) : candidate;
    }

    public static boolean hasInputChecker(MachineRecipe recipe) {
        return recipe != null && recipe.scriptOptions().itemCallbacks().stream()
                .anyMatch(binding -> binding.io() == RecipeModifier.Io.INPUT && binding.checker().isPresent());
    }

    /** Ordinary prototype modifiers must inspect a real matching component key. */
    public static List<Integer> symbolicInputModifierRows(MachineRecipe recipe) {
        var rows = new TreeSet<Integer>();
        for (var binding : recipe.scriptOptions().itemCallbacks()) {
            if (binding.io() != RecipeModifier.Io.INPUT || binding.modifiers().isEmpty()) {
                continue;
            }
            var input = recipe.inputs().get(binding.row());
            if (input.ignoresComponents() || input.matcher().isPresent() && !(input.matcher().orElseThrow() instanceof ItemInputMatcher.Exact)) {
                rows.add(binding.row());
            }
        }

        return List.copyOf(rows);
    }

    private RecipeItemPreparation() {}

    public static RecipeItemCallbacks.Context context(RecipeExecutionTicket ticket, ResourceLocation recipe, Optional<String> thread, int instances) {
        var level = ticket.level();
        var owner = ticket.owner();
        var ownership = ControllerOwnershipApi.inspect(level, owner.structurePosition())
                .orElse(new ControllerOwnership(true, Optional.empty(), Optional.empty(), false));
        return new RecipeItemCallbacks.Context(
                level.dimension().location(),
                owner.structurePosition(),
                owner.structureMachineId(),
                recipe,
                thread.isPresent(),
                thread,
                level.getGameTime(),
                instances,
                RecipeModifier.Io.INPUT,
                0,
                1,
                ownership);
    }

    static InputCheck checkInputs(MachineRecipe recipe, RecipeExecutionTicket ticket, Optional<String> thread, int instances, FrozenRecipeRun run, RecipeItemInputAllocation allocation) {
        if (!hasInputChecker(recipe)) {
            return InputCheck.ALLOWED;
        }
        if (allocation == null || !allocation.matchesInstances(instances)) {
            return InputCheck.STALE;
        }
        var slices = new ArrayList<RecipeItemCallbackService.InputItem>();
        if (!allocation.appendCheckerSlices(ticket, slices)) {
            return InputCheck.STALE;
        }
        return checkCollectedInputs(recipe, ticket, thread, instances, run, allocation, slices);
    }

    private static InputCheck checkCollectedInputs(MachineRecipe recipe, RecipeExecutionTicket ticket, Optional<String> thread, int instances, FrozenRecipeRun run, RecipeItemInputAllocation allocation, List<RecipeItemCallbackService.InputItem> slices) {
        if (!recipe.itemPayments().tools().isEmpty()) {
            var tools = RecipeItemPayments.toolSlices(ticket, recipe, instances, run.parallelInstances() > 1, allocation);
            if (tools.isEmpty()) {
                return InputCheck.STALE;
            }
            slices.addAll(tools.orElseThrow());
        }
        if (recipe.scriptOptions().itemCallbacks().isEmpty()) {
            return InputCheck.ALLOWED;
        }
        var result = RecipeItemCallbackService.checkInputs(
                recipe.scriptOptions(),
                context(ticket, run.recipeId(), thread, instances),
                slices,
                ticket.level().registryAccess(),
                run.preparedItemCallbackEpoch());
        if (!run.preparedItemCallbacksCurrent() || !ticket.dependenciesCurrent()) {
            return InputCheck.STALE;
        }
        return result;
    }
}
