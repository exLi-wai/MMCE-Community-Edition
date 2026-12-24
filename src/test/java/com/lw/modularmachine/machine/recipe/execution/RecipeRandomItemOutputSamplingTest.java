package com.lw.modularmachine.machine.recipe.execution;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.RandomSource;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeRandomItemOutputSamplingTest {

    @Test
    void slicedSelectionsAndFollowingStreamMatchFiveHundredOriginalLayouts() {
        var cases = new Random(918273645);
        double[] chances = { 0, 0.1, 0.5, 0.85, 1 };
        double[] weights = { 0, 1E-17, 0.125, 0.5, 1 };
        for (int sample = 0; sample < 500; sample++) {
            var choices = new ArrayList<RecipeRandomItemOutputs.Choice<String>>();
            int size = cases.nextInt(20) + 1;
            for (int index = 0; index < size; index++) {
                long maximum = cases.nextLong(1000) + 1;
                long minimum = cases.nextBoolean() ? maximum : cases.nextLong(maximum + 1);
                choices.add(new RecipeRandomItemOutputs.Choice<>(
                        "key_" + index % 3, minimum, maximum, index == 0 ? 1 : weights[cases.nextInt(weights.length)]));
            }
            var group = new RecipeRandomItemOutputs.Group<>(
                    choices, chances[cases.nextInt(chances.length)], cases.nextBoolean());
            int instances = cases.nextInt(30) + 1;
            long seed = cases.nextLong();
            var expectedStream = RandomSource.create(seed);
            var expected = original(group, instances, expectedStream);
            var actualStream = RandomSource.create(seed);
            try (var cursor = new RecipeRandomItemOutputs.SampleCursor<>(group, instances, actualStream)) {
                int totalWork = 0;
                while (!cursor.complete()) {
                    assertEquals(0, cursor.advance(0));
                    assertThrows(IllegalStateException.class, cursor::takeResult);
                    int budget = cases.nextInt(11) + 1;
                    int used = cursor.advance(budget);
                    assertTrue(used > 0 && used <= budget);
                    totalWork += used;
                    assertTrue(totalWork < 100_000, "A bounded weighted layout did not terminate");
                }
                assertArrayEquals(expected, cursor.takeResult());
                assertThrows(IllegalStateException.class, cursor::takeResult);
                assertEquals(0, cursor.advance(1));
            }
            assertEquals(expectedStream.nextLong(), actualStream.nextLong(), "A slice changed random draw order");
            assertArrayEquals(expected, RecipeRandomItemOutputs.sample(group, instances, RandomSource.create(seed)));
        }
    }

    @Test
    void groupsShareTheOriginalStreamAcrossFixedDisabledAndWeightedSelections() {
        var expectedStream = RandomSource.create(178233);
        var actualStream = RandomSource.create(178233);
        for (int index = 0; index < 100; index++) {
            double chance = switch (index % 3) {
                case 0 -> 0;
                case 1 -> 0.5;
                default -> 1;
            };
            var group = new RecipeRandomItemOutputs.Group<>(List.of(
                    new RecipeRandomItemOutputs.Choice<>("disabled", 1, 5, 0),
                    new RecipeRandomItemOutputs.Choice<>("small", 0, 7, 1E-17),
                    new RecipeRandomItemOutputs.Choice<>("large", 2, 11, 1)),
                    chance, index % 4 == 0);
            var expected = original(group, 23, expectedStream);
            try (var cursor = new RecipeRandomItemOutputs.SampleCursor<>(group, 23, actualStream)) {
                while (!cursor.complete()) {
                    assertTrue(cursor.advance(1) <= 1);
                }
                assertArrayEquals(expected, cursor.takeResult());
            }
        }
        assertEquals(expectedStream.nextLong(), actualStream.nextLong());
    }

    @Test
    void alternativeVisitsAndEachRejectedQuantityDrawYieldIndependently() {
        var choices = new ArrayList<RecipeRandomItemOutputs.Choice<String>>();
        for (int index = 0; index < 64; index++) {
            choices.add(new RecipeRandomItemOutputs.Choice<>("choice_" + index, 0, 1L << 62, index == 63 ? 1 : 0));
        }
        var group = new RecipeRandomItemOutputs.Group<>(choices, 0.5, false);
        var doubles = new AtomicInteger();
        var longs = new AtomicInteger();
        var stream = scripted(doubles, longs, -2, 0);
        int work = 0;
        try (var cursor = new RecipeRandomItemOutputs.SampleCursor<>(group, 1, stream)) {
            while (!cursor.complete()) {
                int before = doubles.get() + longs.get();
                assertEquals(0, cursor.advance(0));
                assertEquals(before, doubles.get() + longs.get());
                assertEquals(1, cursor.advance(1));
                assertTrue(doubles.get() + longs.get() - before <= 1,
                        "One work consumed multiple chance, choice or rejected quantity draws");
                assertTrue(++work < 200);
            }
            assertArrayEquals(new long[64], cursor.takeResult());
        }
        assertEquals(2, doubles.get());
        assertEquals(2, longs.get(), "The first quantity draw must be rejected before the zero draw succeeds");
        assertTrue(work > choices.size() * 2, "Weight preparation and alternative visits were not budgeted");
    }

    @Test
    void compensatedWeightsAndTheFullNonnegativeLongRangeKeepTheOriginalStream() {
        var choices = new ArrayList<RecipeRandomItemOutputs.Choice<String>>();
        for (int index = 0; index < 257; index++) {
            choices.add(new RecipeRandomItemOutputs.Choice<>("tiny_" + index, 1, 1, 1E-17));
        }
        choices.add(128, new RecipeRandomItemOutputs.Choice<>("one", 1, 1, 1));
        var weighted = new RecipeRandomItemOutputs.Group<>(choices, 1, false);
        var wide = new RecipeRandomItemOutputs.Group<>(
                List.of(new RecipeRandomItemOutputs.Choice<>("full", 0, Long.MAX_VALUE, 1)), 1, true);
        for (int seed = 0; seed < 100; seed++) {
            for (var group : List.of(weighted, wide)) {
                var expectedStream = RandomSource.create(seed);
                var actualStream = RandomSource.create(seed);
                var expected = original(group, 7, expectedStream);
                try (var cursor = new RecipeRandomItemOutputs.SampleCursor<>(group, 7, actualStream)) {
                    while (!cursor.complete()) {
                        assertTrue(cursor.advance(3) <= 3);
                    }
                    assertArrayEquals(expected, cursor.takeResult());
                }
                assertEquals(expectedStream.nextLong(), actualStream.nextLong());
            }
        }
    }

    @Test
    void disabledAndFixedGroupsAvoidUnrelatedDrawsAtMaximumParallelism() {
        var doubles = new AtomicInteger();
        var longs = new AtomicInteger();
        var stream = scripted(doubles, longs);
        var disabled = new RecipeRandomItemOutputs.Group<>(
                List.of(new RecipeRandomItemOutputs.Choice<>("disabled", 1, Long.MAX_VALUE, 1)), 0, false);
        try (var cursor = new RecipeRandomItemOutputs.SampleCursor<>(disabled, Integer.MAX_VALUE, stream)) {
            assertTrue(cursor.complete());
            assertEquals(0, cursor.advance(0));
            assertArrayEquals(new long[1], cursor.takeResult());
        }
        var fixed = new RecipeRandomItemOutputs.Group<>(
                List.of(new RecipeRandomItemOutputs.Choice<>("fixed", 7, 7, 1)), 1, true);
        try (var cursor = new RecipeRandomItemOutputs.SampleCursor<>(fixed, Integer.MAX_VALUE, stream)) {
            int work = 0;
            while (!cursor.complete()) {
                work += cursor.advance(1);
                assertTrue(work < 10);
            }
            assertArrayEquals(new long[] { 7 }, cursor.takeResult());
        }
        assertEquals(1, doubles.get(), "A certain fixed group only draws its original weighted choice");
        assertEquals(0, longs.get(), "A fixed quantity must not consume a quantity draw");
    }

    @Test
    void closedOrOverflowedSamplingCannotPublishScratchAndAbsentFreezeIsUnchanged() {
        var group = new RecipeRandomItemOutputs.Group<>(
                List.of(new RecipeRandomItemOutputs.Choice<>("overflow", Long.MAX_VALUE, Long.MAX_VALUE, 1)), 1, false);
        var cursor = new RecipeRandomItemOutputs.SampleCursor<>(group, 2, RandomSource.create(5));
        assertFalse(cursor.complete());
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(-1));
        assertThrows(IllegalStateException.class, cursor::takeResult);
        assertThrows(ArithmeticException.class, () -> cursor.advance(100));
        assertFalse(cursor.complete());
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(0));
        assertThrows(IllegalStateException.class, cursor::takeResult);
        cursor.close();
        var definition = new CompoundTag();
        var outputs = new ListTag();
        var row = new CompoundTag();
        row.putLong("amount", 10);
        outputs.add(row);
        definition.put("outputs", outputs);
        var expected = definition.copy();
        try (var freeze = new RecipeRandomItemOutputs.FreezeCursor(definition, 5, 1, null)) {
            assertTrue(freeze.complete());
            assertEquals(0, freeze.advance(0));
            assertEquals(0, freeze.advance(1));
            assertEquals(expected, definition);
            assertThrows(IllegalArgumentException.class, () -> freeze.advance(-1));
        }
        assertEquals(expected, definition);
    }

    private static RandomSource scripted(AtomicInteger doubles, AtomicInteger longs, long... draws) {
        return (RandomSource) Proxy.newProxyInstance(RandomSource.class.getClassLoader(), new Class<?>[] { RandomSource.class },
                (proxy, method, arguments) -> {
                    if (method.getName().equals("nextDouble")) {
                        doubles.incrementAndGet();
                        return 0.0D;
                    }
                    if (method.getName().equals("nextLong")) {
                        int index = longs.getAndIncrement();
                        if (index < draws.length) {
                            return draws[index];
                        }
                    }
                    throw new AssertionError("Unexpected random operation: " + method.getName());
                });
    }

    private static <K> long[] original(RecipeRandomItemOutputs.Group<K> group, int instances, RandomSource random) {
        var result = new long[group.alternatives().size()];
        if (group.chance() == 0) {
            return result;
        }
        double weight = group.alternatives().stream().mapToDouble(RecipeRandomItemOutputs.Choice::weight).sum();
        int attempts = group.parallelUnaffected() ? 1 : instances;
        for (int attempt = 0; attempt < attempts; attempt++) {
            if (group.chance() < 1 && random.nextDouble() >= group.chance()) {
                continue;
            }
            double selected = random.nextDouble() * weight;
            int selectedIndex = -1;
            for (int index = 0; index < group.alternatives().size(); index++) {
                var choice = group.alternatives().get(index);
                if (choice.weight() == 0) {
                    continue;
                }
                selectedIndex = index;
                selected -= choice.weight();
                if (selected < 0) {
                    break;
                }
            }
            var choice = group.alternatives().get(selectedIndex);
            result[selectedIndex] = Math.addExact(result[selectedIndex], originalQuantity(choice.minimum(), choice.maximum(), random));
        }
        return result;
    }

    private static long originalQuantity(long minimum, long maximum, RandomSource random) {
        if (minimum == maximum) {
            return minimum;
        }
        long width = maximum - minimum + 1;
        if (width <= 0) {
            return random.nextLong() & Long.MAX_VALUE;
        }
        long bits;
        long value;
        do {
            bits = random.nextLong() >>> 1;
            value = bits % width;
        } while (bits - value + width - 1 < 0);
        return minimum + value;
    }
}
