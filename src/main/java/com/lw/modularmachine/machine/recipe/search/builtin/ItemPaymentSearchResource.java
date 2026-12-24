package com.lw.modularmachine.machine.recipe.search.builtin;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResources;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;

/**
 * Internal built-in recipe search implementation.
 *
 * Internal tool proof; ordinary exact item indexing retains its anchors.
 */
public final class ItemPaymentSearchResource implements RecipeSearchResource {

    private final ResourceInputQuery query;

    public ItemPaymentSearchResource(RecipeCatalog catalog) {
        query = catalog.recipes().unanchoredInputs();
    }

    @Override
    public Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
        return new Captured() {

            @Override
            public ResourceInputQuery inputs() {
                return query;
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                return ResourcePlanningSequence.ready();
            }
        };
    }
}
