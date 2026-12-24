package com.lw.modularmachine.machine.recipe.search.index.fluid;

import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceCandidateSelection;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FluidRecipeIndexBindingTest {

    private static final FluidSelector WATER_MAIN = new FluidSelector("water", "main");
    private static final FluidSelector LAVA_MAIN = new FluidSelector("lava", "main");
    private static final FluidSelector LAVA_CATALYST = new FluidSelector("lava", "catalyst");
    private static final FluidSelector WATER_CATALYST = new FluidSelector("water", "catalyst");

    @Test
    void builtinSearchExtensionRegistryInitializesWithMatchingResourceContract() {
        assertDoesNotThrow(() -> Class.forName("com.lw.modularmachine.machine.recipe.search.RecipeSearchExtensionRegistry"));
    }

    @Test
    void boundFluidGroupsUseOrWithinEachGroupAndAndAcrossGroupsWithSelectorKeys() {
        var groups = List.of(
                List.of(WATER_MAIN, LAVA_MAIN),
                List.of(LAVA_CATALYST));
        var index = RequiredInputIndex.grouped(List.of(new RequiredInputIndex.RecipeInputGroups<>("test:bound_fluid_recipe", groups)));

        // Lava alone satisfies the first group's alternatives, but the second required group is still missing.
        assertEquals(List.of(), select(index, Set.of(LAVA_MAIN)));

        // Either first-group alternative can satisfy that row; all required rows must be present.
        assertEquals(List.of(0), select(index, Set.of(LAVA_MAIN, LAVA_CATALYST)));
        assertEquals(List.of(0), select(index, Set.of(WATER_MAIN, LAVA_CATALYST)));

        // The same fluid on a different selector is not available to either declared row.
        assertEquals(List.of(), select(index, Set.of(WATER_CATALYST, LAVA_MAIN)));
    }

    private static List<Integer> select(RequiredInputIndex<FluidSelector> index, Set<FluidSelector> available) {
        var query = new RequiredInputQuery<>(index, available);
        return ResourceCandidateSelection.select(List.of(query), null).stream().boxed().toList();
    }

    private record FluidSelector(String fluidId, String selector) {}
}
