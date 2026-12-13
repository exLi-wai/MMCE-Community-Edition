package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.machine.recipe.execution.PatternInputTransaction;

/**
 * Internal prepared writes; acquiring this value never grants script
 * permissions. The creator owns this value until it hands it to a transaction
 * or caller. Discarded preparation, including an unacquired value, must receive
 * exactly one {@code resolve(false)} to release its observations. Unacquired
 * rollback never writes a world or publishes notifications; the resolved value
 * cannot be reused.
 */
public interface PreparedRecipeResource extends RecipeResourceParticipant {
  void acquire();

  default boolean current() {
    return true;
  }

  default void addPatterns(PatternInputTransaction patterns) {
  }
}
