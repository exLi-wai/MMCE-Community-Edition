package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RecipeRandomItemOutputArithmeticTest {

    private record Key(int item, int selector) {}

    @Test
    void slicedArithmeticMatchesTheOriginalIndependentRuleAcrossMixedRowsAndGroups() {
        var random = new Random(20261207);
        for (int shape = 0; shape < 300; shape++) {
            var outputs = new ArrayList<RecipeCandidate.Output<Key>>();
            for (int row = 0; row < 1 + random.nextInt(12); row++) {
                outputs.add(new RecipeCandidate.Output<>(key(random), amount(random), random.nextBoolean(),
                        random.nextInt(4) == 0));
            }
            var groups = new ArrayList<RecipeRandomItemOutputs.Group<Key>>();
            for (int group = 0; group < random.nextInt(10); group++) {
                var choices = new ArrayList<RecipeRandomItemOutputs.Choice<Key>>();
                int count = 1 + random.nextInt(12);
                for (int choice = 0; choice < count; choice++) {
                    long maximum = amount(random);
                    choices.add(new RecipeRandomItemOutputs.Choice<>(key(random), 0, maximum,
                            choice == count - 1 || random.nextBoolean() ? 1 : 0));
                }
                groups.add(new RecipeRandomItemOutputs.Group<>(choices, random.nextInt(4) == 0 ? 0 : 0.5,
                        random.nextBoolean()));
            }
            for (boolean aggregate : List.of(false, true)) {
                int expected = reference(outputs, groups, 12345, aggregate);
                try (var cursor = new RecipeRandomItemOutputs.ArithmeticPlanning<>(outputs, groups, 12345, aggregate)) {
                    assertEquals(0, cursor.advance(0));
                    assertFalse(cursor.complete());
                    assertThrows(IllegalStateException.class, cursor::maximum);
                    int visits = 0;
                    while (!cursor.complete()) {
                        assertEquals(0, cursor.advance(0));
                        assertEquals(1, cursor.advance(1));
                        assertTrue(++visits < 5000, "Arithmetic failed to finish its finite declaration");
                    }
                    assertEquals(expected, cursor.maximum(), "Shape " + shape + "/aggregate=" + aggregate);
                    assertEquals(0, cursor.advance(1));
                    assertEquals(expected, cursor.maximum());
                }
                assertEquals(expected, RecipeRandomItemOutputs.arithmeticLimit(outputs, groups, 12345, aggregate));
            }
        }
    }

    @Test
    void duplicateChoicesUseOneMaximumAndAllMergesAndBoundsSpendWork() {
        var outputs = new ArrayList<RecipeCandidate.Output<String>>();
        var choices = new ArrayList<RecipeRandomItemOutputs.Choice<String>>();
        for (int row = 0; row < 65; row++) {
            outputs.add(new RecipeCandidate.Output<>("ordinary_" + row, 2));
            choices.add(new RecipeRandomItemOutputs.Choice<>("duplicate", row, row + 1, 1));
        }
        var groups = List.of(new RecipeRandomItemOutputs.Group<>(choices, 1, false));
        int work = 0;
        try (var cursor = new RecipeRandomItemOutputs.ArithmeticPlanning<>(outputs, groups, Integer.MAX_VALUE, true)) {
            while (!cursor.complete()) {
                assertEquals(1, cursor.advance(1));
                work++;
            }
            assertEquals(Integer.MAX_VALUE, cursor.maximum());
            assertTrue(work >= 65 + 65 + 1 + 66,
                    "The source rows, duplicate scans, group merge and each distinct scaled bound require owner work");
        }
        long quarter = Long.MAX_VALUE / 4;
        var nearLimit = new RecipeRandomItemOutputs.Group<>(List.of(
                new RecipeRandomItemOutputs.Choice<>("same", quarter, quarter, 1),
                new RecipeRandomItemOutputs.Choice<>("same", quarter + 1, quarter + 1, 1)), 1, false);
        assertEquals(3, RecipeRandomItemOutputs.arithmeticLimit(List.of(), List.of(nearLimit), 100, true));
    }

    @Test
    void fixedOverflowIgnoredRowsAndDisabledGroupsKeepTheirExistingSupport() {
        var required = List.of(new RecipeCandidate.Output<>("same", 1),
                new RecipeCandidate.Output<>("same", Long.MAX_VALUE, false, true));
        var disabled = new RecipeRandomItemOutputs.Group<>(
                List.of(new RecipeRandomItemOutputs.Choice<>("same", Long.MAX_VALUE, Long.MAX_VALUE, 1)), 0, false);
        assertEquals(1, drain(required, List.of(disabled), 30, true));
        assertEquals(30, drain(required, List.of(disabled), 30, false));
        var fixed = List.of(new RecipeCandidate.Output<>("same", Long.MAX_VALUE, true));
        var extra = new RecipeRandomItemOutputs.Group<>(
                List.of(new RecipeRandomItemOutputs.Choice<>("same", 1, 1, 1)), 1, true);
        assertEquals(0, drain(fixed, List.of(extra), 30, true));
        var sameMaximum = List.of(new RecipeCandidate.Output<>("same", Long.MAX_VALUE),
                new RecipeCandidate.Output<>("same", 1));
        assertEquals(0, drain(sameMaximum, List.of(), 30, true));
        assertEquals(0, drain(required, List.of(extra), 0, true));
    }

    @Test
    void closingPartialArithmeticRejectsFurtherWorkAndDoesNotConsumeCallerLists() {
        var outputs = new ArrayList<RecipeCandidate.Output<String>>();
        outputs.add(new RecipeCandidate.Output<>("first", 1));
        outputs.add(new RecipeCandidate.Output<>("second", 1));
        var before = List.copyOf(outputs);
        var cursor = new RecipeRandomItemOutputs.ArithmeticPlanning<>(outputs,
                List.<RecipeRandomItemOutputs.Group<String>>of(), 5, true);
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(-1));
        assertEquals(1, cursor.advance(1));
        assertFalse(cursor.complete());
        assertThrows(IllegalStateException.class, cursor::maximum);
        cursor.close();
        cursor.close();
        assertFalse(cursor.complete());
        assertThrows(IllegalArgumentException.class, () -> cursor.advance(0));
        assertThrows(IllegalStateException.class, cursor::maximum);
        assertEquals(before, outputs);
    }

    private static <K> int drain(List<RecipeCandidate.Output<K>> outputs,
                                 List<RecipeRandomItemOutputs.Group<K>> groups, int limit, boolean aggregate) {
        try (var cursor = new RecipeRandomItemOutputs.ArithmeticPlanning<>(outputs, groups, limit, aggregate)) {
            int visits = 0;
            while (!cursor.complete()) {
                assertEquals(0, cursor.advance(0));
                assertEquals(1, cursor.advance(1));
                assertTrue(++visits < 1000);
            }
            return cursor.maximum();
        }
    }

    private static Key key(Random random) {
        return new Key(random.nextInt(4), random.nextInt(3));
    }

    private static long amount(Random random) {
        return random.nextInt(6) == 0 ? Long.MAX_VALUE / (1 + random.nextInt(6)) : 1 + random.nextInt(1000);
    }

    private static <K> int reference(List<RecipeCandidate.Output<K>> outputs,
                                     List<RecipeRandomItemOutputs.Group<K>> groups, int limit, boolean aggregate) {
        Map<K, Long> fixed = new HashMap<>();
        Map<K, Long> scaled = new HashMap<>();
        try {
            for (var output : outputs) {
                if (output.ignoreOutputCheck()) {
                    if (aggregate && !output.parallelUnaffected()) {
                        limit = (int) Math.min(limit, Long.MAX_VALUE / output.count());
                    }
                } else {
                    (aggregate && output.parallelUnaffected() ? fixed : scaled)
                            .merge(output.key(), output.count(), Math::addExact);
                }
            }
            for (var group : groups) {
                if (group.chance() == 0) {
                    continue;
                }
                Map<K, Long> largest = new HashMap<>();
                for (var choice : group.alternatives()) {
                    if (choice.weight() > 0) {
                        largest.merge(choice.key(), choice.maximum(), Math::max);
                    }
                }
                var total = aggregate && group.parallelUnaffected() ? fixed : scaled;
                largest.forEach((key, amount) -> total.merge(key, amount, Math::addExact));
            }
            for (var entry : scaled.entrySet()) {
                limit = (int) Math.min(limit, (Long.MAX_VALUE - fixed.getOrDefault(entry.getKey(), 0L)) / entry.getValue());
            }
            return limit;
        } catch (ArithmeticException overflow) {
            return 0;
        }
    }
}
