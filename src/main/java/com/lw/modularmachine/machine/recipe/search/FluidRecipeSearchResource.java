package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.FluidRequirement;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeSearchCondition;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.fluid.FluidRecipeIndex;
import java.util.List;
import java.util.Map;

/**
 * Fluid identity coarse filter, component/count checks and exact output layout.
 */
final class FluidRecipeSearchResource implements RecipeSearchResource {
  private final RecipeCatalog catalog;
  private final FluidRecipeIndex index;
  private final Map<RecipeSearchCondition, List<FluidRecipeIndex.Key>> leafKeys;

  FluidRecipeSearchResource(RecipeCatalog catalog) {
    this.catalog = catalog;
    var ids = catalog.recipes().candidates().stream().map(RecipeCandidate::id).toList();
    index = FluidRecipeIndex.withBoundClauses(ids,
        id -> RecipeSearchExtensionRegistry.hasConditionalRule(
            catalog.definition(id), RecipeModifier.Target.FLUID, RecipeModifier.Io.INPUT)
            ? List.of() : catalog.fluidInputRequirements(id),
        catalog::selectors, catalog::fluidSearchBindings);
    leafKeys = RecipeConditionLeafKeys.fluids(catalog.conditionLeaves(ResourceType.FLUID));
  }

  @Override
  public Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
    var fluids = resources.fluids(ticket);
    var query = fluids.inputQuery(index).withLeafKeys(leafKeys);

    return new Captured() {
      private FluidOutputLayout layout;

      @Override
      public ResourceInputQuery inputs() {
        return query;
      }

      @Override
      public boolean independentPhysicalInputQuery() {
        return true;
      }

      @Override
      public boolean available(String recipeId, MachineRecipe definition) {
        var selectors = definition == null ? catalog.selectors(recipeId) : definition.selectors();
        var requiredInputs = definition == null ? catalog.fluidInputRequirements(recipeId) : definition
            .fluidInputRequirements();
        // Empty tanks are shared by output keys. The outputs() gate owns their
        // exact allocation under the caller's budget.
        return fluids.inputsAvailable(requiredInputs, selectors.fluidInput());
      }

      @Override
      public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
        if (layout == null) {
          layout = new FluidOutputLayout(ticket, ticket.level().registryAccess());
        }
        var planning = layout.planRequirements(
            requiredOutputs(recipeId, definition),
            definition == null ? catalog.selectors(recipeId).fluidOutput() : definition.selectors().fluidOutput());

        return new ResourcePlanningAdapter<>(planning::status, planning::advance);
      }
    };
  }

  private List<FluidRequirement> requiredOutputs(String recipeId, MachineRecipe definition) {
    return definition == null ? catalog.guaranteedFluidOutputs(recipeId) : definition
        .guaranteedFluidOutputRequirements();
  }
}
