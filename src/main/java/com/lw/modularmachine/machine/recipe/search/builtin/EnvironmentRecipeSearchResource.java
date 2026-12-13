package com.lw.modularmachine.machine.recipe.search.builtin;

import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResources;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentConditionPlanning;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import java.util.List;
import java.util.Set;

/** Internal built-in recipe search implementation. */
public final class EnvironmentRecipeSearchResource implements RecipeSearchResource {
  private final ResourceInputQuery query;

  public EnvironmentRecipeSearchResource(RecipeCatalog catalog) {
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
        var data = definition.resourceData().get(RecipeResourceDefinitions.ENVIRONMENT);
        return EnvironmentRecipeExecution.plan(ticket, data);
      }

      @Override
      public boolean inputCurrent(String recipeId, MachineRecipe definition, RecipeResourcePlanning plan) {
        return plan instanceof EnvironmentConditionPlanning environment && environment.searchCurrent(ticket);
      }

      @Override
      public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
        return new ResourcePlanningSequence(List.of());
      }
    };
  }
}
