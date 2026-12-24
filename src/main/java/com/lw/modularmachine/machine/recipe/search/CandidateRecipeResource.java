package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Output;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Per-candidate exact checks for resources with no pure item/key index. */
public final class CandidateRecipeResource<D> implements RecipeSearchResource {

    private final ResourceInputQuery query;
    private final RecipeResourceType<D> type;
    private final BiPredicate<RecipeExecutionTicket, D> available;
    private final BiFunction<RecipeExecutionTicket, D, RecipeResourcePlanning> outputs;

    public CandidateRecipeResource(RecipeCatalog catalog, RecipeResourceType<D> type, BiPredicate<RecipeExecutionTicket, D> available, BiFunction<RecipeExecutionTicket, D, RecipeResourcePlanning> outputs) {
        this.type = type;
        this.available = available;
        this.outputs = outputs;
        query = catalog.recipes().unanchoredInputs();
    }

    /** Conditions have a typed input witness and no output capacity to reserve. */
    static <D, P extends Output> RecipeSearchResourceRegistry.Factory condition(RecipeResourceType<D> type, Class<P> witness, BiFunction<RecipeExecutionTicket, D, P> plan) {
        return catalog -> planned(
                catalog,
                type,
                data -> true,
                witness,
                plan,
                (ticket, data) -> new ResourcePlanningSequence(List.of()));
    }

    /**
     * Capture an input witness only for declarations that actually require startup
     * input.
     */
    public static <D, P extends Output> RecipeSearchResource planned(RecipeCatalog catalog, RecipeResourceType<D> type, Predicate<D> needsInput, Class<P> witness, BiFunction<RecipeExecutionTicket, D, P> inputs, BiFunction<RecipeExecutionTicket, D, RecipeResourcePlanning> outputs) {
        var query = catalog.recipes().unanchoredInputs();
        return (ticket, resources) -> new Captured() {

            @Override
            public ResourceInputQuery inputs() {
                return query;
            }

            @Override
            public RecipeResourcePlanning planInput(String recipeId, MachineRecipe definition) {
                var data = definition.resourceData().get(type);
                return needsInput.test(data) ? inputs.apply(ticket, data) : new ResourcePlanningSequence(List.of());
            }

            @Override
            public boolean inputCurrent(String recipeId, MachineRecipe definition, RecipeResourcePlanning plan) {
                return !needsInput.test(definition.resourceData().get(type)) || witness.isInstance(plan) && witness.cast(plan).searchCurrent(ticket);
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                return outputs.apply(ticket, definition.resourceData().get(type));
            }
        };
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
                return available.test(ticket, definition.resourceData().get(type));
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                return outputs.apply(ticket, definition.resourceData().get(type));
            }
        };
    }
}
