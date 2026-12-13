package com.lw.modularmachine.machine.recipe.search.builtin;

import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResources;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.buffered.BufferedRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import java.util.List;
import java.util.Set;
import java.util.function.ToLongFunction;

/** Internal built-in recipe search implementation. */
public final class BufferedInputRecipeSearchResource<D> implements RecipeSearchResource {
  private final ResourceInputQuery query;
  private final RecipeResourceType<D> type;
  private final BufferedRecipeExecution<D> execution;
  private final ToLongFunction<D> quantity;

  public BufferedInputRecipeSearchResource(RecipeCatalog catalog, RecipeResourceType<D> type, BufferedRecipeExecution<D> execution, ToLongFunction<D> quantity) {
    this.type = type;
    this.execution = execution;
    this.quantity = quantity;
    var entries = catalog.recipes().candidates().stream()
        .map(candidate -> new RequiredInputIndex.RecipeInputs<String>(candidate.id(), List.of())).toList();
    query = new RequiredInputQuery<>(new RequiredInputIndex<>(entries), Set.of());
  }

  @Override
  public Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
    return new Captured() {
      @Override
      public ResourceInputQuery inputs() {
        return query;
      }

      @Override
      public RecipeResourcePlanning planInput(String recipeId, MachineRecipe definition) {
        if (quantity.applyAsLong(definition.resourceData().get(type)) == 0) {
          return new ResourcePlanningSequence(List.of());
        }
        return execution.inputs(ticket, definition.resourceData().get(type));
      }

      @Override
      public boolean inputCurrent(String recipeId, MachineRecipe definition, RecipeResourcePlanning plan) {
        return quantity.applyAsLong(definition.resourceData().get(type)) == 0
            || plan instanceof RecipeResourceExecution.Output selected && selected.searchCurrent(ticket);
      }

      @Override
      public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
        return execution.outputs(ticket, definition.resourceData().get(type));
      }
    };
  }
}
