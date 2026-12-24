package com.lw.modularmachine.machine.recipe.execution;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TriggeredItemSamplingTest {

    @Test
    void slicedDrawsMatchTheOriginalDueRowAlgorithm() {
        var cases = new Random(0x71527);
        for (int sample = 0; sample < 500; sample++) {
            int instances = 1 + cases.nextInt(200);
            long unit = 1 + cases.nextInt(1000);
            long seed = cases.nextLong();
            double chance = cases.nextDouble();
            int tick = 1 + cases.nextInt(1000);
            int index = cases.nextInt(256);
            var original = new Random(seed ^ 0x5AF1B012A357FC11L ^ ((long) tick << 32) ^ index);
            long expected = 0;
            for (int draw = 0; draw < instances; draw++) {
                if (original.nextDouble() < chance) {
                    expected += unit;
                }
            }
            var cursor = TickRowSampling.triggeredItem(unit * instances, instances, chance, seed, tick, index);
            int work = 0;
            while (!cursor.complete()) {
                assertEquals(0, cursor.advance(0));
                int used = cursor.advance(1 + sample % 7);
                assertTrue(used > 0 && used <= 1 + sample % 7);
                work += used;
            }
            assertEquals(instances, work);
            assertEquals(expected, cursor.amount());
        }
    }

    @Test
    void eachParallelDrawConsumesOneWorkAndTheResultDoesNotDrawAgain() {
        var cursor = TickRowSampling.triggeredItem(70_000, 10_000, 0.5, 918273, 7, 3);
        assertThrows(IllegalStateException.class, cursor::amount);
        for (int draw = 0; draw < 10_000; draw++) {
            assertFalse(cursor.complete());
            assertEquals(0, cursor.advance(0));
            assertEquals(1, cursor.advance(1));
        }
        assertTrue(cursor.complete());
        long amount = cursor.amount();
        assertEquals(0, cursor.advance(100));
        assertEquals(amount, cursor.amount());
    }

    @Test
    void deterministicAndFixedRowsPreserveLongAmountsWithoutParallelEnumeration() {
        var zero = TickRowSampling.triggeredItem(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 1, 1, 0);
        var full = TickRowSampling.triggeredItem(Integer.MAX_VALUE, Integer.MAX_VALUE, 1, 1, 1, 0);
        assertTrue(zero.complete() && full.complete());
        assertEquals(0, zero.advance(0));
        assertEquals(0, full.advance(1));
        assertEquals(0, zero.amount());
        assertEquals(Integer.MAX_VALUE, full.amount());
        var fixed = TickRowSampling.triggeredItem(Long.MAX_VALUE, 1, 1, 91, 3, 7);
        assertEquals(Long.MAX_VALUE, fixed.amount());
        var sampled = TickRowSampling.triggeredItem(Long.MAX_VALUE - 1, 2, 0.5, 91, 3, 7);
        sampled.advance(2);
        assertTrue(sampled.amount() >= 0 && sampled.amount() <= Long.MAX_VALUE - 1);
    }

    @Test
    void invalidScopesAndClosedCursorsCannotPublishResults() {
        assertThrows(IllegalArgumentException.class, () -> TickRowSampling.triggeredItem(3, 2, 0.5, 1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> TickRowSampling.triggeredItem(2, 2, Double.NaN, 1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> TickRowSampling.triggeredItem(2, 2, 0.5, 1, 0, 0));
        var cursor = TickRowSampling.triggeredItem(20, 20, 0.5, 1, 1, 0);
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(-1));
        cursor.advance(3);
        cursor.close();
        assertFalse(cursor.complete());
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(1));
        assertThrows(IllegalStateException.class, cursor::amount);
    }
}
