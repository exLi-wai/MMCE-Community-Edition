package com.lw.modularmachine.machine.recipe.search.builtin;

import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResources;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import java.util.List;
import java.util.Set;

/**
 * Internal built-in recipe search implementation.
 *
 * Internal tool/fuel proof; ordinary exact item indexing retains its anchors.
 */
public final class ItemPaymentSearchResource implements RecipeSearchResource {
  private final RequiredInputQuery<String> query;

  public ItemPaymentSearchResource(RecipeCatalog catalog) {
    var index = new RequiredInputIndex<>(
        catalog.recipes().candidates().stream()
            .map(candidate -> new RequiredInputIndex.RecipeInputs<String>(candidate.id(), List.of())).toList());
    query = new RequiredInputQuery<>(index, Set.of());
  }

  @Override
  public Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
    return new Captured() {
      @Override
      public ResourceInputQuery inputs() {
        return query;
      }

      @Override
      public boolean available(String recipeId, MachineRecipe definition) {
        // Item hooks run in the budgeted planning step, after native anchors.
        return true;
      }

      @Override
      public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
        return new RecipeResourcePlanning() {
          @Override
          public Status status() {
            return Status.READY;
          }
          @Override
          public Progress advance(int workBudget) {
            return new Progress(Status.READY, 0);
          }
        };
      }
    };
  }
}
