package com.lw.modularmachine.machine.recipe.resource.fluid;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.execution.TickRowSampling;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FluidTickSamplingTest {

    @Test
    void slicedDrawsMatchTheOriginalIndependentRowAlgorithm() {
        var cases = new Random(693841);
        double[] chances = { 0, 0.1, 0.5, 0.9, 1 };
        for (int sample = 0; sample < 500; sample++) {
            int instances = cases.nextInt(300) + 1;
            int full = instances * (cases.nextInt(100) + 1);
            double chance = chances[cases.nextInt(chances.length)];
            long seed = cases.nextLong();
            int progress = cases.nextInt(1000);
            int row = cases.nextInt(256);
            var io = cases.nextBoolean() ? RecipeModifier.Io.INPUT : RecipeModifier.Io.OUTPUT;
            var expectedRandom = new Random(
                    seed ^ (io == RecipeModifier.Io.OUTPUT ? 0x1162BACE5D729FD1L : 0x3E48F1FC41A27D63L) ^ ((long) progress << 32) ^ row);
            int successes = chance == 1 ? instances : 0;
            if (chance > 0 && chance < 1) {
                for (int attempt = 0; attempt < instances; attempt++) {
                    if (expectedRandom.nextDouble() < chance) {
                        successes++;
                    }
                }
            }
            try (var cursor = TickRowSampling.fluid(full, instances, chance, seed, io, progress, row)) {
                assertEquals(0, cursor.advance(0));
                int work = 0;
                while (!cursor.complete()) {
                    int allowance = cases.nextInt(29) + 1;
                    int used = cursor.advance(allowance);
                    assertTrue(used > 0 && used <= allowance);
                    work += used;
                }
                assertEquals(chance > 0 && chance < 1 ? instances : 0, work);
                assertEquals(Math.multiplyExact(full / instances, successes), cursor.amount());
                assertEquals(0, cursor.advance(1));
            }
        }
    }

    @Test
    void eachRandomDrawConsumesOneWorkAndZeroCannotAdvanceIt() {
        try (var cursor = TickRowSampling.fluid(10_000, 10_000, 0.5, 23, RecipeModifier.Io.OUTPUT, 7, 3)) {
            for (int draw = 0; draw < 10_000; draw++) {
                assertFalse(cursor.complete());
                assertEquals(0, cursor.advance(0));
                assertEquals(1, cursor.advance(1));
            }
            assertTrue(cursor.complete());
            assertTrue(cursor.amount() > 0 && cursor.amount() < 10_000);
        }
    }

    @Test
    void certainAndZeroChanceRowsNeedNoInstanceLoop() {
        for (double chance : new double[] { 0, 1 }) {
            try (var cursor = TickRowSampling
                    .fluid(Integer.MAX_VALUE, Integer.MAX_VALUE, chance, 4, RecipeModifier.Io.INPUT, 0, 0)) {
                assertTrue(cursor.complete());
                assertEquals(0, cursor.advance(1));
                assertEquals(chance == 1 ? Integer.MAX_VALUE : 0, cursor.amount());
            }
        }
    }

    @Test
    void invalidFrozenQuantitiesAndClosedCursorsAreRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> TickRowSampling.fluid(3, 2, 0.5, 1, RecipeModifier.Io.INPUT, 0, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> TickRowSampling.fluid(1, 1, Double.NaN, 1, RecipeModifier.Io.INPUT, 0, 0));
        var cursor = TickRowSampling.fluid(1, 1, 0.5, 1, RecipeModifier.Io.INPUT, 0, 0);
        assertThrows(IllegalStateException.class, cursor::amount);
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(-1));
        cursor.close();
        assertFalse(cursor.complete());
        assertThrows(IllegalStateException.class, cursor::amount);
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(1));
        cursor.close();
    }
}
