package com.lw.modularmachine.machine.recipe.search.index.energy;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceCandidateSelection;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnergyRecipeIndexTest {

    private static final String RECIPE = "test:energy_ports";
    private static final RecipeSearchBinding.EnergyPort INPUT_MAIN = hatch(RecipeModifier.Io.INPUT, "main");
    private static final RecipeSearchBinding.EnergyPort OUTPUT_MAIN = hatch(RecipeModifier.Io.OUTPUT, "main");
    private static final RecipeSearchBinding.EnergyPort INPUT_OTHER = hatch(RecipeModifier.Io.INPUT, "other");
    private static final RecipeSearchBinding.EnergyPort OUTPUT_OTHER = hatch(RecipeModifier.Io.OUTPUT, "other");
    private static final RecipeSearchBinding.EnergyPort INPUT_EMPTY = hatch(RecipeModifier.Io.INPUT, "");

    @Test
    void inputAndOutputPresenceAreIndependentRequiredConditions() {
        var index = index(List.of(INPUT_MAIN, OUTPUT_MAIN));

        assertEquals(List.of(), select(index, Set.of(INPUT_MAIN)));
        assertEquals(List.of(), select(index, Set.of(OUTPUT_MAIN)));
        assertEquals(List.of(0), select(index, Set.of(INPUT_MAIN, OUTPUT_MAIN)));
    }

    @Test
    void oppositeRoleCannotSubstituteForAnInputEvenWithTheSameSelector() {
        var index = index(List.of(INPUT_MAIN));

        assertEquals(List.of(), select(index, Set.of(OUTPUT_MAIN)));
        assertEquals(List.of(0), select(index, Set.of(INPUT_MAIN)));
    }

    @Test
    void differentAndEmptySelectorsRemainIsolatedForBothRoles() {
        var index = index(List.of(INPUT_MAIN, OUTPUT_OTHER));

        assertEquals(List.of(), select(index, Set.of(INPUT_OTHER, OUTPUT_OTHER)));
        assertEquals(List.of(), select(index, Set.of(INPUT_MAIN, OUTPUT_MAIN)));
        assertEquals(List.of(), select(index, Set.of(INPUT_EMPTY, OUTPUT_OTHER)));
        assertEquals(List.of(0), select(index, Set.of(INPUT_MAIN, OUTPUT_OTHER)));

        var empty = index(List.of(INPUT_EMPTY));
        assertEquals(List.of(), select(empty, Set.of(INPUT_MAIN)));
        assertEquals(List.of(0), select(empty, Set.of(INPUT_EMPTY)));
    }

    @Test
    void recipesWithoutEnergyConditionsRemainUnanchored() {
        var index = index(List.of());

        assertFalse(index.inputs().hasAnchors());
        assertEquals(List.of(0), select(index, Set.of()));
    }

    @Test
    void zeroAndOneWorkSlicesDoNotExposeAnUnfinishedAndProof() {
        var index = index(List.of(INPUT_MAIN, OUTPUT_OTHER));
        var matcher = new RequiredInputQuery<>(index.inputs(), Set.of(INPUT_MAIN, OUTPUT_OTHER)).matcher(0);

        assertEquals(0, matcher.advance(0));
        assertFalse(matcher.complete());
        assertThrows(IllegalStateException.class, matcher::matches);
        assertEquals(1, matcher.advance(1));
        assertFalse(matcher.complete());
        assertThrows(IllegalStateException.class, matcher::matches);
        assertEquals(1, matcher.advance(1));
        assertTrue(matcher.complete());
        assertTrue(matcher.matches());
    }

    @Test
    void allowedRecipeIdsAndQueryCursorRetainOwningCatalogRankOrder() {
        var recipeIds = List.of("test:z_first", "test:a_second", "test:unanchored", "test:last");
        var requirements = Map.of(
                recipeIds.get(0), List.of(INPUT_MAIN),
                recipeIds.get(1), List.of(OUTPUT_MAIN),
                recipeIds.get(3), List.of(INPUT_MAIN, OUTPUT_MAIN));
        var index = new EnergyRecipeIndex(recipeIds, id -> requirements.getOrDefault(id, List.of()));
        var query = new RequiredInputQuery<>(index.inputs(), Set.of(INPUT_MAIN, OUTPUT_MAIN));
        var allowed = Set.of(recipeIds.get(3), recipeIds.get(0), recipeIds.get(2));

        assertEquals(List.of(0, 2, 3), query.select(allowed).stream().boxed().toList());
        var cursor = query.candidateRanks(allowed, recipeIds.size());
        assertEquals(0, cursor.advance(0));
        assertFalse(cursor.complete());
        for (int visit = 0; !cursor.complete() && visit < 64; visit++) {
            assertTrue(cursor.advance(1) <= 1);
        }
        assertTrue(cursor.complete());
        assertEquals(0, cursor.nextRank());
        assertEquals(2, cursor.nextRank());
        assertEquals(3, cursor.nextRank());
        assertEquals(-1, cursor.nextRank());
    }

    @Test
    void allSmallHatchSnapshotsAgreeWithReferenceRoleAndSelectorConditions() {
        var recipeIds = List.of("test:both", "test:input", "test:output", "test:empty", "test:free");
        var requirements = Map.of(
                recipeIds.get(0), List.of(INPUT_MAIN, OUTPUT_OTHER),
                recipeIds.get(1), List.of(INPUT_MAIN),
                recipeIds.get(2), List.of(OUTPUT_MAIN),
                recipeIds.get(3), List.of(INPUT_EMPTY));
        var domain = List.of(INPUT_MAIN, OUTPUT_MAIN, INPUT_OTHER, OUTPUT_OTHER, INPUT_EMPTY);
        var index = new EnergyRecipeIndex(recipeIds, id -> requirements.getOrDefault(id, List.of()));

        for (int mask = 0; mask < (1 << domain.size()); mask++) {
            var available = new HashSet<RecipeSearchBinding.EnergyPort>();
            for (int bit = 0; bit < domain.size(); bit++) {
                if ((mask & (1 << bit)) != 0) {
                    available.add(domain.get(bit));
                }
            }
            var expected = IntStream.range(0, recipeIds.size())
                    .filter(rank -> available.containsAll(requirements.getOrDefault(recipeIds.get(rank), List.of())))
                    .boxed().toList();

            assertEquals(expected, select(index, available), "snapshot " + mask);
        }
    }

    private static RecipeSearchBinding.EnergyPort hatch(RecipeModifier.Io io, String selector) {
        return new RecipeSearchBinding.EnergyPort(io, selector);
    }

    private static EnergyRecipeIndex index(List<RecipeSearchBinding.EnergyPort> hatches) {
        return new EnergyRecipeIndex(List.of(RECIPE), ignored -> hatches);
    }

    private static List<Integer> select(EnergyRecipeIndex index, Set<RecipeSearchBinding.EnergyPort> available) {
        var query = new RequiredInputQuery<>(index.inputs(), available);
        return ResourceCandidateSelection.select(List.of(query), null).stream().boxed().toList();
    }
}
