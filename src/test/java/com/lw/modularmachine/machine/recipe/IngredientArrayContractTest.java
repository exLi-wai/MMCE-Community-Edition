package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IngredientArrayContractTest {

    private static final RecipeModifier SPEED = new RecipeModifier(
            RecipeModifier.Target.DURATION,
            RecipeModifier.Io.INPUT,
            RecipeModifier.Operation.MULTIPLY,
            0.5,
            false);

    @Test
    void nonItemQuantityRangesAreRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new IngredientArrayData.Choice(
                        "chemical",
                        Optional.empty(),
                        Optional.empty(),
                        Optional.of(ResourceLocation.parse("mekanism:hydrogen")),
                        3,
                        1,
                        Optional.empty(),
                        List.of(),
                        1,
                        3));
    }

    @Test
    void catalystRulesApplyOnlyForASelectedAlternative() {
        var choice = new IngredientArrayData.Choice(
                "chemical",
                Optional.empty(),
                Optional.empty(),
                Optional.of(ResourceLocation.parse("mekanism:hydrogen")),
                10,
                1,
                Optional.empty(),
                List.of());
        assertThrows(
                IllegalArgumentException.class,
                () -> new IngredientArrayData.Group(List.of(choice), 1, false, "", false, List.of(), List.of(SPEED)));
        var catalyst = new IngredientArrayData.Group(
                List.of(choice),
                1,
                false,
                "",
                true,
                List.of("Optional speed catalyst"),
                List.of(SPEED));
        var data = new IngredientArrayData(List.of(catalyst));
        assertEquals(List.of(SPEED), RecipeIngredientArrayResolution.selectedRules(data, new int[] { 0 }));
        assertTrue(RecipeIngredientArrayResolution.selectedRules(data, new int[] { -1 }).isEmpty());
        var required = new IngredientArrayData(List.of(new IngredientArrayData.Group(List.of(choice), 1, false, "")));
        assertThrows(
                IllegalArgumentException.class,
                () -> RecipeIngredientArrayResolution.selectedRules(required, new int[] { -1 }));
    }
}
