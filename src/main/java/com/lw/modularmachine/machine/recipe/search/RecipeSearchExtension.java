package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionContract;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import net.minecraft.resources.ResourceLocation;

import java.util.Set;

/**
 * A typed recipe-search extension. Extensions describe how a recipe
 * participates in candidate screening; they never own a live inventory or a
 * payment lease.
 *
 * <p>
 * The registry freezes compiled extensions for one catalog generation. An
 * extension that cannot prove a necessary input condition is placed in the
 * explicit fallback set rather than being allowed to reject a candidate.
 * </p>
 */
public interface RecipeSearchExtension {

    ResourceLocation id();

    /** Resource domains whose catalog data this compiled extension inspects. */
    Set<ResourceType> resources();

    /**
     * Data-only proof metadata validated against the frozen registration. The
     * default is conservative so an extension cannot accidentally create a
     * false-negative index.
     */
    default RecipeSearchExtensionContract contract() {
        return RecipeSearchExtensionContract.conservative(resources());
    }

    /**
     * Whether this extension contributes behavior for the recipe. Definition is
     * null for candidates that have no native machine-recipe definition.
     */
    boolean applies(String recipeId, MachineRecipe definition);

    /**
     * Compiles the extension's necessary input rows for one recipe. Returning
     * null selects conservative fallback for that recipe. The binding is
     * interpreted by the core's bounded matcher language, never by an extension
     * supplied inventory query.
     */
    default RecipeSearchBinding bind(String recipeId, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition) {
        return null;
    }

    /** Whether this particular recipe has a complete, sound index from this extension. */
    default boolean indexable(String recipeId, MachineRecipe definition) {
        return false;
    }

    /** Whether the extension needs the normal input-preparation path. */
    default boolean transformsInputs(String recipeId, MachineRecipe definition) {
        return applies(recipeId, definition);
    }

    /**
     * External extensions may inspect undeclared hatches and disable locked restart.
     */
    default boolean external() {
        return false;
    }
}
