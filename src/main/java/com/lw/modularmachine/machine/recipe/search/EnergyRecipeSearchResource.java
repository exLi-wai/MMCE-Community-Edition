package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.RecipeSearchCondition;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.energy.EnergyRecipeIndex;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stable energy port identities only; FE admission and payment stay in their existing phase owners. */
final class EnergyRecipeSearchResource implements RecipeSearchResource {
  private final EnergyRecipeIndex index;
  private final RequiredInputQuery<RecipeSearchBinding.EnergyPort> unindexed;
  private final Map<RecipeSearchCondition, List<RecipeSearchBinding.EnergyPort>> leafKeys;

  EnergyRecipeSearchResource(RecipeCatalog catalog) {
    var ids = catalog.recipes().candidates().stream().map(RecipeCandidate::id).toList();
    index = EnergyRecipeIndex.withBoundClauses(ids, catalog::energySearchBindings);
    unindexed = new RequiredInputQuery<>(new EnergyRecipeIndex(ids, Map.of()).inputs(), Set.of());
    leafKeys = RecipeConditionLeafKeys.energy(catalog.conditionLeaves(ResourceType.ENERGY));
  }

  @Override
  public Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
    // Replenishment rechecks capture only exact planning state and do not rerun the item/port bootstrap.
    // That path gets no exclusion proof rather than scanning ports outside the owner's budget.
    ResourceInputQuery query;
    if (resources.energyPortsCaptured(ticket)) {
      query = RequiredInputQuery.fromImmutableSnapshot(index.inputs(), resources.energyPorts(ticket)).withLeafKeys(leafKeys);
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
        // Port presence grants neither storage space nor permission to insert FE.
        return new ResourcePlanningSequence(List.of());
      }
    };
  }
}
