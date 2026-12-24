package com.lw.modularmachine.machine.recipe.search.index.chemical;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceCandidateSelection;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChemicalRecipeIndexBindingTest {

    private static final String RECIPE = "test:bound_chemical_recipe";
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("test:hydrogen");
    private static final ResourceLocation OXYGEN = ResourceLocation.parse("test:oxygen");
    private static final ResourceLocation CHLORINE = ResourceLocation.parse("test:chlorine");
    private static final ChemicalResourceKey HYDROGEN_MAIN = new ChemicalResourceKey(HYDROGEN, "main");
    private static final ChemicalResourceKey OXYGEN_MAIN = new ChemicalResourceKey(OXYGEN, "main");
    private static final ChemicalResourceKey CHLORINE_CATALYST = new ChemicalResourceKey(CHLORINE, "catalyst");

    @Test
    void boundChemicalGroupsUseOrWithinEachGroupAndAndAcrossGroups() {
        var index = index(List.of(
                new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN, OXYGEN)),
                new RecipeSearchBinding.ChemicalGroup("catalyst", List.of(CHLORINE))));

        assertEquals(List.of(), select(index, Set.of(OXYGEN_MAIN)));
        assertEquals(List.of(), select(index, Set.of(CHLORINE_CATALYST)));
        assertEquals(List.of(0), select(index, Set.of(HYDROGEN_MAIN, CHLORINE_CATALYST)));
        assertEquals(List.of(0), select(index, Set.of(OXYGEN_MAIN, CHLORINE_CATALYST)));
    }

    @Test
    void nativeRowsRemainRequiredAlongsideBoundAlternativesWithoutRewritingChance() {
        var nativeRow = new ChemicalRequirement(CHLORINE, 37, "catalyst", 0.25D);
        var index = new ChemicalRecipeIndex(
                List.of(RECIPE),
                Map.of(RECIPE, List.of(nativeRow)),
                ignored -> List.of(new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN, OXYGEN))));

        assertEquals(List.of(), select(index, Set.of(HYDROGEN_MAIN)));
        assertEquals(List.of(), select(index, Set.of(CHLORINE_CATALYST)));
        assertEquals(List.of(0), select(index, Set.of(OXYGEN_MAIN, CHLORINE_CATALYST)));
        assertEquals(37, nativeRow.amount());
        assertEquals(0.25D, nativeRow.chance());
    }

    @Test
    void nativeInputRowsUseAndInTheExistingTwoArgumentConstructor() {
        var index = new ChemicalRecipeIndex(List.of(RECIPE), Map.of(RECIPE, List.of(
                new ChemicalRequirement(HYDROGEN, 1, "main"),
                new ChemicalRequirement(CHLORINE, 1, "catalyst"))));

        assertEquals(List.of(), select(index, Set.of(HYDROGEN_MAIN)));
        assertEquals(List.of(), select(index, Set.of(CHLORINE_CATALYST)));
        assertEquals(List.of(0), select(index, Set.of(HYDROGEN_MAIN, CHLORINE_CATALYST)));
    }

    @Test
    void emptyAndNamedSelectorsAreDistinctEvenForTheSameChemical() {
        var index = index(List.of(new RecipeSearchBinding.ChemicalGroup("", List.of(HYDROGEN))));

        assertEquals(List.of(), select(index, Set.of(HYDROGEN_MAIN)));
        assertEquals(List.of(), select(index, Set.of(new ChemicalResourceKey(HYDROGEN, "other"))));
        assertEquals(List.of(0), select(index, Set.of(new ChemicalResourceKey(HYDROGEN, ""))));
    }

    @Test
    void recipesWithoutChemicalConditionsRemainUnanchored() {
        var index = new ChemicalRecipeIndex(List.of(RECIPE), Map.of());

        assertFalse(index.inputs().hasAnchors());
        assertEquals(List.of(0), select(index, Set.of()));
    }

    @Test
    void lowBudgetLeavesRequiredGroupProofPendingUntilEveryGroupIsChecked() {
        var index = index(List.of(
                new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN)),
                new RecipeSearchBinding.ChemicalGroup("main", List.of(OXYGEN)),
                new RecipeSearchBinding.ChemicalGroup("catalyst", List.of(CHLORINE))));
        var query = new RequiredInputQuery<>(index.inputs(), Set.of(HYDROGEN_MAIN, OXYGEN_MAIN, CHLORINE_CATALYST));
        var matcher = query.matcher(0);

        assertEquals(0, matcher.advance(0));
        assertFalse(matcher.complete());
        assertThrows(IllegalStateException.class, matcher::matches);
        assertEquals(1, matcher.advance(1));
        assertFalse(matcher.complete());
        assertThrows(IllegalStateException.class, matcher::matches);
        assertEquals(1, matcher.advance(1));
        assertFalse(matcher.complete());
        assertEquals(1, matcher.advance(1));
        assertTrue(matcher.complete());
        assertTrue(matcher.matches());
    }

    @Test
    void actualChemicalIndexMatchesReferenceGroupsAcrossAllSmallSnapshots() {
        var groups = List.of(
                new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN, OXYGEN)),
                new RecipeSearchBinding.ChemicalGroup("catalyst", List.of(CHLORINE)));
        var nativeKey = new ChemicalResourceKey(OXYGEN, "");
        var index = new ChemicalRecipeIndex(List.of(RECIPE), Map.of(RECIPE, List.of(
                new ChemicalRequirement(OXYGEN, 1, ""))), ignored -> groups);
        var domain = List.of(HYDROGEN_MAIN, OXYGEN_MAIN, CHLORINE_CATALYST, nativeKey,
                new ChemicalResourceKey(CHLORINE, "main"));

        for (int mask = 0; mask < (1 << domain.size()); mask++) {
            var available = new HashSet<ChemicalResourceKey>();
            for (int bit = 0; bit < domain.size(); bit++) {
                if ((mask & (1 << bit)) != 0) {
                    available.add(domain.get(bit));
                }
            }
            boolean expected = available.contains(nativeKey) && available.contains(CHLORINE_CATALYST) && (available.contains(HYDROGEN_MAIN) || available.contains(OXYGEN_MAIN));

            assertEquals(expected ? List.of(0) : List.of(), select(index, available), "snapshot " + mask);
        }
    }

    private static ChemicalRecipeIndex index(List<RecipeSearchBinding.ChemicalGroup> groups) {
        return new ChemicalRecipeIndex(List.of(RECIPE), Map.of(), ignored -> groups);
    }

    private static List<Integer> select(ChemicalRecipeIndex index, Set<ChemicalResourceKey> available) {
        var query = new RequiredInputQuery<>(index.inputs(), available);
        return ResourceCandidateSelection.select(List.of(query), null).stream().boxed().toList();
    }
}
