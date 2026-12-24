package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChemicalRecipeSamplingCursorTest {

    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");

    @Test
    void arbitrarySlicesPreserveTheIndependentOriginalSamplingReference() {
        var scenarios = new Random(918273);
        for (int scenario = 0; scenario < 500; scenario++) {
            int instances = 1 + scenarios.nextInt(40);
            long seed = scenarios.nextLong();
            int progress = scenarios.nextInt(5) - 1;
            var io = scenarios.nextBoolean() ? RecipeModifier.Io.INPUT : RecipeModifier.Io.OUTPUT;
            var rows = new ArrayList<ChemicalRequirement>();
            for (int row = 0, count = scenarios.nextInt(12); row < count; row++) {
                double chance = switch (scenarios.nextInt(5)) {
                    case 0 -> 0;
                    case 1 -> 1;
                    default -> scenarios.nextDouble();
                };
                rows.add(new ChemicalRequirement(row % 2 == 0 ? HYDROGEN : OXYGEN,
                        instances * (1L + scenarios.nextInt(100)), "row_" + row, chance, scenarios.nextBoolean()));
            }
            var expected = reference(rows, seed, instances, io, progress);
            try (var cursor = new ChemicalRecipeSampling.Cursor(rows, seed, instances, io, progress)) {
                assertEquals(0, cursor.advance(0));
                assertFalse(cursor.complete());
                assertThrows(IllegalStateException.class, cursor::result);
                while (!cursor.complete()) {
                    int budget = 1 + scenarios.nextInt(7);
                    int used = cursor.advance(budget);
                    assertTrue(used > 0 && used <= budget);
                    assertEquals(0, cursor.advance(0));
                }
                assertEquals(expected, cursor.result(), "Scenario " + scenario);
                assertEquals(expected, ChemicalRecipeSampling.sample(rows, seed, instances, io, progress));
                assertEquals(0, cursor.advance(1));
                assertThrows(UnsupportedOperationException.class, () -> cursor.result().clear());
            }
        }
    }

    @Test
    void oneWorkPerDrawCannotSynchronouslyFinishAnEntireParallelRow() {
        int instances = 10_000;
        var rows = List.of(new ChemicalRequirement(HYDROGEN, instances * 7L, "feed", 0.4));
        try (var cursor = new ChemicalRecipeSampling.Cursor(rows, 42, instances, RecipeModifier.Io.INPUT, -1)) {
            assertEquals(1, cursor.advance(1));
            assertFalse(cursor.complete());
            for (int draw = 0; draw < instances; draw++) {
                assertEquals(1, cursor.advance(1));
                assertFalse(cursor.complete());
            }
            assertEquals(1, cursor.advance(1));
            assertFalse(cursor.complete());
            assertEquals(1, cursor.advance(1));
            assertTrue(cursor.complete());
            assertEquals(reference(rows, 42, instances, RecipeModifier.Io.INPUT, -1), cursor.result());
        }
    }

    @Test
    void deterministicRowsDoNotConsumeRandomDrawsOrPerInstanceWork() {
        int instances = Integer.MAX_VALUE;
        var deterministic = List.of(new ChemicalRequirement(HYDROGEN, instances, "zero", 0),
                new ChemicalRequirement(OXYGEN, instances, "one", 1, true));
        try (var cursor = new ChemicalRecipeSampling.Cursor(deterministic, 7, instances, RecipeModifier.Io.INPUT, -1)) {
            assertEquals(5, cursor.advance(5));
            assertTrue(cursor.complete());
            assertEquals(List.of(new ChemicalRequirement(OXYGEN, instances, "one", 1, true)), cursor.result());
        }
        var mixed = List.of(new ChemicalRequirement(HYDROGEN, 20, "zero", 0),
                new ChemicalRequirement(OXYGEN, 20, "one", 1),
                new ChemicalRequirement(HYDROGEN, 20, "random", 0.5));
        assertEquals(reference(mixed, 17, 20, RecipeModifier.Io.INPUT, -1),
                ChemicalRecipeSampling.sample(mixed, 17, 20, RecipeModifier.Io.INPUT, -1));
    }

    @Test
    void longQuantitiesAndTheFinalIntegerDrawIndexStayExact() {
        var row = new ChemicalRequirement(HYDROGEN, Long.MAX_VALUE, "feed", 1, true);
        try (var cursor = new ChemicalRecipeSampling.Cursor(List.of(row), 0, 1, RecipeModifier.Io.OUTPUT, 0)) {
            assertEquals(3, cursor.advance(3));
            assertEquals(List.of(row), cursor.result());
        }
    }

    @Test
    void invalidDivisibilityIsCheckedOnTheBudgetedRowVisit() {
        var rows = List.of(new ChemicalRequirement(HYDROGEN, 3, "", 0.5));
        try (var cursor = new ChemicalRecipeSampling.Cursor(rows, 0, 2, RecipeModifier.Io.INPUT, -1)) {
            assertEquals(0, cursor.advance(0));
            assertThrows(IllegalArgumentException.class, () -> cursor.advance(1));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new ChemicalRecipeSampling.Cursor(rows, 0, 0, RecipeModifier.Io.INPUT, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new ChemicalRecipeSampling.Cursor(rows, 0, 1, RecipeModifier.Io.INPUT, -2));
    }

    @Test
    void closeDiscardsPendingRowsAndPreventsFurtherUse() {
        var cursor = new ChemicalRecipeSampling.Cursor(
                List.of(new ChemicalRequirement(HYDROGEN, 100, "feed", 0.5)), 0, 100, RecipeModifier.Io.INPUT, -1);
        assertEquals(2, cursor.advance(2));
        cursor.close();
        cursor.close();
        assertFalse(cursor.complete());
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(0));
        assertThrows(IllegalStateException.class, cursor::result);
    }

    private static List<ChemicalRequirement> reference(List<ChemicalRequirement> rows, long seed, int instances, RecipeModifier.Io io, int progress) {
        long domain = io == RecipeModifier.Io.INPUT ? 0x16A8B348C96AC3BFL : 0x67E95C90FD643253L;
        var random = new Random(seed ^ domain ^ (progress < 0 ? 0 : 0x9E3779B97F4A7C15L * (progress + 1L)));
        var sampled = new ArrayList<ChemicalRequirement>();
        for (var row : rows) {
            int successes = row.chance() == 1 ? instances : 0;
            if (row.chance() > 0 && row.chance() < 1) {
                for (int attempt = 0; attempt < instances; attempt++) {
                    if (random.nextDouble() < row.chance()) {
                        successes++;
                    }
                }
            }
            if (successes > 0) {
                sampled.add(new ChemicalRequirement(row.chemical(), row.amount() / instances * successes,
                        row.selector(), 1, row.ignoreOutputCheck()));
            }
        }
        return sampled;
    }
}
