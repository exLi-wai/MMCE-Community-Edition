package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.MachineRecipe;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.ApiStatus;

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
@ApiStatus.Internal
public interface RecipeSearchExtension {
  ResourceLocation id();

  /**
   * Whether this extension contributes behavior for the recipe. Definition is
   * null for candidates that have no native machine-recipe definition.
   */
  boolean applies(String recipeId, MachineRecipe definition);

  /** Whether the extension needs the normal input-preparation path. */
  default boolean transformsInputs(String recipeId, MachineRecipe definition) {
    return applies(recipeId, definition);
  }

  /**
   * External extensions may inspect undeclared ports and disable locked restart.
   */
  default boolean external() {
    return false;
  }
}
