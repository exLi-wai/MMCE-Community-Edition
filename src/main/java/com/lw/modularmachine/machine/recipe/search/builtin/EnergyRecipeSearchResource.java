package com.lw.modularmachine.machine.recipe.search.builtin;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResources;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.energy.EnergyRecipeIndex;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Internal built-in recipe search implementation. Stable energy hatch identities
 * only; FE admission and payment stay in their existing phase owners.
 */
public final class EnergyRecipeSearchResource implements RecipeSearchResource {

    private final EnergyRecipeIndex index;
    private final RequiredInputQuery<RecipeSearchBinding.EnergyPort> unindexed;
    private final Map<RecipeSearchCondition, List<RecipeSearchBinding.EnergyPort>> leafKeys;

    public EnergyRecipeSearchResource(RecipeCatalog catalog) {
        var ids = catalog.recipes().candidates().stream().map(RecipeCandidate::id).toList();
        index = EnergyRecipeIndex.withBoundClauses(ids, catalog::energySearchBindings);
        unindexed = new RequiredInputQuery<>(new EnergyRecipeIndex(ids, Map.of()).inputs(), Set.of());
        leafKeys = RecipeConditionLeafKeys.energy(catalog.conditionLeaves(ResourceType.ENERGY));
    }

    @Override
    public Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
        // Replenishment rechecks capture only exact planning state and do not rerun the item/hatch bootstrap.
        // That path gets no exclusion proof rather than scanning hatches outside the owner's budget.
        ResourceInputQuery query;
        if (resources.energyHatchesCaptured(ticket)) {
            query = RequiredInputQuery.fromImmutableSnapshot(index.inputs(), resources.energyHatches(ticket)).withLeafKeys(leafKeys);
        } else {
            query = unindexed;
        }

        return new Captured() {

            @Override
            public ResourceInputQuery inputs() {
                return query;
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                // Hatch presence grants neither storage space nor permission to insert FE.
                return new ResourcePlanningSequence(List.of());
            }
        };
    }
}
