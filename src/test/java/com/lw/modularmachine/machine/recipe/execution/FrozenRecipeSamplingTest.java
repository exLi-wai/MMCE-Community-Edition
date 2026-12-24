package com.lw.modularmachine.machine.recipe.execution;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrozenRecipeSamplingTest {

    @Test
    void itemCursorMatchesTheOriginalWholeStreamForFiveHundredFrozenLayouts() {
        var cases = new Random(713592);
        double[] chances = { 0, 0.2, 0.5, 0.8, 1 };
        for (int sample = 0; sample < 500; sample++) {
            int instances = cases.nextInt(35) + 1;
            long seed = cases.nextLong();
            var rows = new ListTag();
            for (int index = 0; index < cases.nextInt(12) + 1; index++) {
                var row = item(index);
                long maximum = cases.nextInt(100) + 1;
                row.putLong("amount", maximum);
                row.putDouble("chance", chances[cases.nextInt(chances.length)]);
                row.putBoolean("parallel_unaffected", cases.nextBoolean());
                if (cases.nextBoolean()) {
                    row.putLong("min_amount", cases.nextLong(maximum + 1));
                    row.putLong("max_amount", maximum);
                }
                rows.add(row);
            }
            var original = rows.copy();
            var expected = originalItems(rows, seed, instances);
            try (var cursor = new FrozenRecipeSampling.ItemCursor(rows, seed, instances)) {
                drainSlices(cursor, cases);
                assertEquals(expected, cursor.takeResult());
                assertThrows(IllegalStateException.class, cursor::takeResult);
            }
            assertEquals(original, rows);
            assertEquals(expected, FrozenRecipeSampling.sampledOutputs(rows, seed, instances));
        }
    }

    @Test
    void fluidCursorPreservesBothOriginalDomains() {
        var cases = new Random(893312);
        double[] chances = { 0, 0.15, 0.5, 0.85, 1 };
        for (int sample = 0; sample < 500; sample++) {
            int instances = cases.nextInt(40) + 1;
            long seed = cases.nextLong();
            var rows = new ListTag();
            for (int index = 0; index < cases.nextInt(10) + 1; index++) {
                var row = new CompoundTag();
                row.putString("id", "minecraft:water");
                row.putString("selector", "fluid_" + index);
                boolean fixed = cases.nextBoolean();
                row.putBoolean("parallel_unaffected", fixed);
                row.putInt("amount", (fixed ? 1 : instances) * (cases.nextInt(1000) + 1));
                if (index % 4 == 0) {
                    row.putDouble("chance", cases.nextBoolean() ? 0 : 1);
                } else {
                    row.putDouble("chance", chances[cases.nextInt(chances.length)]);
                }
                rows.add(row);
            }
            var original = rows.copy();
            for (boolean input : new boolean[] { false, true }) {
                var expected = originalFluids(rows, seed, instances, input);
                try (var cursor = new FrozenRecipeSampling.FluidCursor(rows, seed, instances, input)) {
                    drainSlices(cursor, cases);
                    assertEquals(expected, cursor.takeResult());
                }
                assertEquals(expected, FrozenRecipeSampling.sampledFluids(rows, seed, instances, input));
            }
            assertEquals(original, rows);
        }
    }

    @Test
    void itemChanceAndSuccessfulRangeCallsSpendSeparateWork() {
        var rows = new ListTag();
        var row = item(0);
        row.putLong("amount", 5);
        row.putLong("max_amount", 5);
        row.putLong("min_amount", 1);
        row.putDouble("chance", 0.5);
        rows.add(row);
        long seed = 512871;
        var original = new Random(seed);
        int successes = 0;
        for (int attempt = 0; attempt < 10_000; attempt++) {
            if (original.nextDouble() < 0.5) {
                successes++;
                original.nextLong(5);
            }
        }
        int work = 0;
        try (var cursor = new FrozenRecipeSampling.ItemCursor(rows, seed, 10_000)) {
            while (!cursor.complete()) {
                assertEquals(0, cursor.advance(0));
                assertEquals(1, cursor.advance(1));
                work++;
            }
            assertEquals(10_000 + successes + 3, work);
            assertEquals(originalItems(rows, seed, 10_000), cursor.takeResult());
        }
    }

    @Test
    void certainFixedQuantitiesAndZeroChanceStayConstantForMaxIntInstances() {
        for (double chance : new double[] { 0, 1 }) {
            var items = new ListTag();
            var row = item(0);
            row.putLong("amount", 1);
            row.putDouble("chance", chance);
            items.add(row);
            try (var cursor = new FrozenRecipeSampling.ItemCursor(items, 17, Integer.MAX_VALUE)) {
                assertEquals(0, cursor.advance(0));
                assertFalse(cursor.complete());
                assertEquals(3, cursor.advance(4));
                var result = cursor.takeResult();
                assertEquals(chance == 1 ? 1 : 0, result.size());
                if (chance == 1) {
                    assertEquals(Integer.MAX_VALUE, result.getCompound(0).getLong("amount"));
                }
            }
            var fluids = new ListTag();
            var fluid = new CompoundTag();
            fluid.putInt("amount", Integer.MAX_VALUE);
            fluid.putDouble("chance", chance);
            fluids.add(fluid);
            try (var cursor = new FrozenRecipeSampling.FluidCursor(fluids, 17, Integer.MAX_VALUE, false)) {
                assertEquals(3, cursor.advance(4));
                var result = cursor.takeResult();
                assertEquals(chance == 1 ? 1 : 0, result.size());
                if (chance == 1) {
                    assertEquals(Integer.MAX_VALUE, result.getCompound(0).getInt("amount"));
                }
            }
        }
    }

    @Test
    void longRangeOverflowKeepsTheOriginalInterpretation() {
        var rows = new ListTag();
        var range = item(0);
        range.putLong("amount", Long.MAX_VALUE);
        range.putLong("max_amount", Long.MAX_VALUE);
        range.putLong("min_amount", 0);
        range.putBoolean("parallel_unaffected", true);
        rows.add(range);
        assertEquals(originalItems(rows, 1917, 2), FrozenRecipeSampling.sampledOutputs(rows, 1917, 2));
    }

    @Test
    void samplingNeverTreatsMalformedChanceAsGuaranteed() {
        var rows = new ListTag();
        var row = item(1);
        row.putInt("amount", 4);
        row.putFloat("chance", 0);
        rows.add(row);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeSampling.sampledOutputs(rows, 0, 4));
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeSampling.sampledFluids(rows, 0, 4, false));
    }

    @Test
    void closedIncompleteAndInvalidFluidDivisibilityAreRejected() {
        var cursor = new FrozenRecipeSampling.ItemCursor(new ListTag(), 0, 1);
        assertThrows(IllegalStateException.class, cursor::takeResult);
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(-1));
        cursor.close();
        assertFalse(cursor.complete());
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(0));
        assertThrows(IllegalStateException.class, cursor::takeResult);
        cursor.close();
        var fluids = new ListTag();
        var fluid = new CompoundTag();
        fluid.putInt("amount", 3);
        fluids.add(fluid);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeSampling.sampledFluids(fluids, 0, 2, false));
        fluid.putDouble("chance", 0);
        assertTrue(FrozenRecipeSampling.sampledFluids(fluids, 0, 2, false).isEmpty());
    }

    private static void drainSlices(FrozenRecipeSampling.Cursor cursor, Random cases) {
        while (!cursor.complete()) {
            assertEquals(0, cursor.advance(0));
            int allowance = cases.nextInt(17) + 1;
            int used = cursor.advance(allowance);
            assertTrue(used > 0 && used <= allowance);
        }
    }

    private static CompoundTag item(int index) {
        var row = new CompoundTag();
        var stack = new CompoundTag();
        stack.putString("id", "minecraft:stone");
        var components = new CompoundTag();
        components.putString("minecraft:custom_name", "{\"text\":\"row" + index + "\"}");
        stack.put("components", components);
        row.put("stack", stack);
        row.putString("selector", "item_" + index);
        row.putBoolean("ignore_output_check", index % 2 == 0);
        return row;
    }

    private static ListTag originalItems(ListTag source, long seed, int instances) {
        var random = new Random(seed);
        var result = new ListTag();
        for (int i = 0; i < source.size(); i++) {
            var row = source.getCompound(i);
            double chance = row.contains("chance", Tag.TAG_DOUBLE) ? row.getDouble("chance") : 1;
            int attempts = row.getBoolean("parallel_unaffected") ? 1 : instances;
            long total = 0;
            long maximum = row.getLong("amount");
            long minimum = row.getLong("max_amount") > 0 ? row.getLong("min_amount") : maximum;
            if (chance >= 1 && minimum == maximum) {
                total = Math.multiplyExact(maximum, attempts);
            } else if (chance > 0) {
                for (int attempt = 0; attempt < attempts; attempt++) {
                    if (chance >= 1 || random.nextDouble() < chance) {
                        long quantity = maximum;
                        if (minimum != maximum) {
                            long width = maximum - minimum + 1;
                            quantity = width <= 0 ? random.nextLong() & Long.MAX_VALUE : minimum + random.nextLong(width);
                        }
                        total = Math.addExact(total, quantity);
                    }
                }
            }
            if (total != 0) {
                var copy = row.copy();
                copy.putLong("amount", total);
                copy.remove("chance");
                copy.remove("parallel_unaffected");
                copy.remove("min_amount");
                copy.remove("max_amount");
                result.add(copy);
            }
        }
        return result;
    }

    private static ListTag originalFluids(ListTag source, long seed, int instances, boolean input) {
        var random = new Random(seed ^ (input ? 0x52AA06AB184ECB22L : 0x73BFE15FD01F13B7L));
        var result = new ListTag();
        for (int index = 0; index < source.size(); index++) {
            var row = source.getCompound(index);
            double chance = row.contains("chance", Tag.TAG_ANY_NUMERIC) ? row.getDouble("chance") : 1;
            int attempts = row.getBoolean("parallel_unaffected") ? 1 : instances;
            int successes = chance >= 1 ? attempts : 0;
            if (chance > 0 && chance < 1) {
                for (int attempt = 0; attempt < attempts; attempt++) {
                    if (random.nextDouble() < chance) {
                        successes++;
                    }
                }
            }
            if (successes > 0) {
                int full = row.getInt("amount");
                if (full % attempts != 0) {
                    throw new IllegalArgumentException("Invalid original fluid quantity");
                }
                var copy = row.copy();
                copy.putInt("amount", Math.multiplyExact(full / attempts, successes));
                copy.remove("chance");
                copy.remove("parallel_unaffected");
                result.add(copy);
            }
        }
        return result;
    }
}
