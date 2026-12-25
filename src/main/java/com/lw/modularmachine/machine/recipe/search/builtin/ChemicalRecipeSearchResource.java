package com.lw.modularmachine.machine.recipe.search.builtin;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.ChemicalOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchExtensionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResources;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningAdapter;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.chemical.ChemicalRecipeIndex;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Internal built-in recipe search implementation.
 *
 * Chemical startup anchors and exact counts use one captured physical input
 * view.
 */
public final class ChemicalRecipeSearchResource implements RecipeSearchResource {

    private final ChemicalRecipeIndex index;
    private final Map<RecipeSearchCondition, List<ChemicalResourceKey>> leafKeys;

    public ChemicalRecipeSearchResource(RecipeCatalog catalog) {
        var ids = catalog.recipes().candidates().stream().map(RecipeCandidate::id).toList();
        var inputs = new HashMap<String, List<ChemicalRequirement>>();
        for (var id : ids) {
            var definition = catalog.definition(id);
            if (definition != null && !RecipeSearchExtensionRegistry.hasConditionalRule(
                    definition, RecipeModifier.Target.CHEMICAL, RecipeModifier.Io.INPUT)) {
                inputs.put(id, definition.chemicals().inputs());
            }
        }
        index = ChemicalRecipeIndex.withBoundClauses(ids, inputs, catalog::chemicalSearchBindings);
        leafKeys = RecipeConditionLeafKeys.chemicals(catalog.conditionLeaves(ResourceType.CHEMICAL));
    }

    @Override
    public Captured capture(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
        Set<ChemicalResourceKey> keys = index.inputs().hasAnchors() || !leafKeys.isEmpty() ? resources.chemicalInputKeys(ticket) : Set.of();
        var query = new RequiredInputQuery<>(index.inputs(), keys).withLeafKeys(leafKeys);
        var availability = new InputAvailability(ticket);

        return new Captured() {

            @Override
            public ResourceInputQuery inputs() {
                return query;
            }

            @Override
            public boolean available(String recipeId, MachineRecipe definition) {
                return definition == null || definition.chemicals().inputs().isEmpty() || availability.available(definition.chemicals().inputs());
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                var planning = new ChemicalOutputLayout(ticket).plan(
                        definition == null ? List.of() : definition.chemicals().outputs().stream().filter(row -> row.chance() == 1)
                                .toList());

                return new ResourcePlanningAdapter<>(planning::status, planning::advance);
            }
        };
    }

    /** Exact detached counts for this one input view; no payment authority. */
    static final class InputAvailability {

        private record TankImage(long revision, String selector, ChemicalStackData chemical) {}

        private final Map<ChemicalResourceKey, BigInteger> amounts;

        InputAvailability(RecipeExecutionTicket ticket) {
            ticket.requireServerThread();
            var captured = new HashMap<Object, TankImage>();
            var totals = new HashMap<ChemicalResourceKey, BigInteger>();
            for (var hatch : ticket.hatches()) {
                if (hatch.kind() != HatchKind.CHEMICAL_INPUT) {
                    continue;
                }
                var image = new TankImage(hatch.revision(), hatch.selector(), hatch.chemical());
                var previous = captured.putIfAbsent(hatch.physicalIdentity(), image);
                if (previous != null) {
                    if (!previous.equals(image)) {
                        // One physical tank cannot provide independent selector balances or
                        // disagreeing captured contents within this authoritative view.
                        throw new UpgradeRecipeCheckHandlers.StaleException();
                    }
                    continue;
                }
                if (!image.chemical().isEmpty()) {
                    totals.merge(
                            new ChemicalResourceKey(image.chemical().chemical(), image.selector()),
                            BigInteger.valueOf(image.chemical().amount()),
                            BigInteger::add);
                }
            }
            amounts = Map.copyOf(totals);
        }

        boolean available(List<ChemicalRequirement> requirements) {
            var required = new HashMap<ChemicalResourceKey, BigInteger>();
            for (var row : requirements) {
                var key = new ChemicalResourceKey(row.chemical(), row.selector());
                var total = required.merge(key, BigInteger.valueOf(row.amount()), BigInteger::add);
                if (total.compareTo(amounts.getOrDefault(key, BigInteger.ZERO)) > 0) {
                    return false;
                }
            }

            return true;
        }
    }
}
