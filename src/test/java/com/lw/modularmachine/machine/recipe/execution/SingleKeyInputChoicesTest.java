package com.lw.modularmachine.machine.recipe.execution;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SingleKeyInputChoicesTest {

    @Test
    void theLastRequiredRowChangesFastestAcrossUnconstrainedRows() {
        var choices = new SingleKeyInputChoices<String>(3, (row, key) -> true);
        choices.require(0, "main");
        choices.require(2, "main");
        choices.add("main", "A");
        choices.add("main", "B");
        choices.seal();

        assertEquals(List.of(
                Arrays.asList("A", null, "A"),
                Arrays.asList("A", null, "B"),
                Arrays.asList("B", null, "A"),
                Arrays.asList("B", null, "B")), collect(choices, 3, 1));
    }

    @Test
    void selectorDomainsPreserveTheirOwnFirstAppearanceOrderAndDeduplicate() {
        var choices = new SingleKeyInputChoices<String>(2, (row, key) -> true);
        choices.require(0, "red");
        choices.require(1, "blue");
        choices.add("red", "B");
        choices.add("blue", "C");
        choices.add("red", "A");
        choices.add("red", "B");
        choices.add("blue", "A");
        choices.add("blue", "C");
        choices.add("unused", "ignored");
        choices.seal();

        assertEquals(2, choices.domainCount());
        assertEquals(4, choices.retainedKeyCount());
        assertEquals(List.of(
                List.of("B", "C"), List.of("B", "A"),
                List.of("A", "C"), List.of("A", "A")), collect(choices, 2, 2));
    }

    @Test
    void eachRowFiltersTheSharedDomainWithoutChangingItsOwnCandidateOrder() {
        var choices = new SingleKeyInputChoices<String>(2,
                (row, key) -> row == 0 ? !key.equals("A") : !key.equals("B"));
        choices.require(0, "");
        choices.require(1, "");
        for (var key : List.of("A", "B", "C")) {
            choices.add("", key);
        }
        choices.seal();

        assertEquals(List.of(
                List.of("B", "A"), List.of("B", "C"),
                List.of("C", "A"), List.of("C", "C")), collect(choices, 2, 1));
    }

    @Test
    void equalHashesDoNotMergeDifferentExactIdentities() {
        var choices = new SingleKeyInputChoices<CollisionKey>(1, (row, key) -> true);
        choices.require(0, "");
        choices.add("", new CollisionKey(3));
        choices.add("", new CollisionKey(7));
        choices.add("", new CollisionKey(3));
        choices.add("", new CollisionKey(11));
        choices.seal();

        assertEquals(3, choices.retainedKeyCount());
        assertEquals(List.of(
                List.of(new CollisionKey(3)), List.of(new CollisionKey(7)),
                List.of(new CollisionKey(11))), collect(choices, 1, 1));
    }

    @Test
    void hundredsOfRowsRetainOneSharedKeyDomain() {
        var choices = new SingleKeyInputChoices<Integer>(400, (row, key) -> true);
        for (int row = 0; row < 400; row++) {
            choices.require(row, "shared");
        }
        for (int key = 0; key < 64; key++) {
            choices.add("shared", key);
            choices.add("shared", key);
            choices.add("unrelated", key);
        }
        choices.seal();
        finish(choices, 1);

        assertTrue(choices.ready());
        assertEquals(1, choices.domainCount());
        assertEquals(64, choices.retainedKeyCount());
        for (int row = 0; row < 400; row++) {
            assertEquals(0, choices.selected(row));
        }
    }

    @Test
    void aRequiredRowWithNoLegalCandidateExhaustsWithoutPublishingPartialChoices() {
        var choices = new SingleKeyInputChoices<String>(2, (row, key) -> row == 0);
        choices.require(0, "main");
        choices.require(1, "main");
        choices.add("main", "A");
        choices.seal();
        finish(choices, 1);

        assertTrue(choices.exhausted());
        assertFalse(choices.ready());
        assertThrows(IllegalStateException.class, () -> choices.selected(0));
        assertThrows(IllegalStateException.class, choices::beginNext);

        var empty = new SingleKeyInputChoices<String>(1, (row, key) -> true);
        empty.require(0, "missing");
        empty.seal();
        finish(empty, 1);
        assertTrue(empty.exhausted());
    }

    @Test
    void noRequiredRowsHaveOneUnconstrainedCombinationAndDoNotCallTheMatcher() {
        int[] calls = { 0 };
        var choices = new SingleKeyInputChoices<String>(3, (row, key) -> {
            calls[0]++;
            return true;
        });
        choices.add("ignored", "A");
        choices.seal();

        assertEquals(List.of(Arrays.asList(null, null, null)), collect(choices, 3, 1));
        assertEquals(0, calls[0]);
        assertEquals(0, choices.domainCount());
        assertEquals(0, choices.retainedKeyCount());
    }

    @Test
    void zeroAndOneWorkKeepUnfinishedSelectionsHiddenAndChargeMatcherVisits() {
        int[] calls = { 0 };
        var choices = new SingleKeyInputChoices<Integer>(2, (row, key) -> {
            calls[0]++;
            return key >= row + 1;
        });
        choices.require(0, "");
        choices.require(1, "");
        for (int key = 0; key < 4; key++) {
            choices.add("", key);
        }
        choices.seal();
        assertFalse(choices.ready());
        assertFalse(choices.exhausted());
        assertEquals(0, choices.advance(0));
        assertEquals(0, calls[0]);
        assertThrows(IllegalStateException.class, () -> choices.selected(0));
        assertThrows(IllegalArgumentException.class, () -> choices.advance(-1));

        for (int visit = 0; visit < 100_000 && !choices.ready() && !choices.exhausted(); visit++) {
            int previous = calls[0];
            int used = choices.advance(1);
            assertTrue(used > 0 && used <= 1);
            assertTrue(calls[0] - previous <= used);
            int after = calls[0];
            assertEquals(0, choices.advance(0));
            assertEquals(after, calls[0]);
            if (!choices.ready() && !choices.exhausted()) {
                assertThrows(IllegalStateException.class, () -> choices.selected(0));
            }
        }
        assertTrue(choices.ready());
        assertEquals(1, choices.selected(0));
        assertEquals(2, choices.selected(1));
        choices.beginNext();
        assertFalse(choices.ready());
        assertFalse(choices.exhausted());
        assertThrows(IllegalStateException.class, () -> choices.selected(1));
        int previous = calls[0];
        assertEquals(0, choices.advance(0));
        assertEquals(previous, calls[0]);
        finish(choices, 1);
        assertTrue(choices.ready());
        assertEquals(1, choices.selected(0));
        assertEquals(3, choices.selected(1));
    }

    @Test
    void sealingClosesDomainMutationAndOnlyReadySelectionsCanAdvanceTheProduct() {
        var choices = new SingleKeyInputChoices<String>(2, (row, key) -> true);
        choices.require(0, "");
        choices.add("", "A");
        assertTrue(choices.required(0));
        assertFalse(choices.required(1));
        assertThrows(IllegalStateException.class, choices::beginNext);
        choices.seal();
        assertThrows(IllegalStateException.class, () -> choices.require(1, "other"));
        assertThrows(IllegalStateException.class, () -> choices.add("", "B"));
        assertThrows(IllegalStateException.class, choices::beginNext);
        finish(choices, 1);
        assertEquals("A", choices.selected(0));
        assertNull(choices.selected(1));
        choices.beginNext();
        finish(choices, 1);
        assertTrue(choices.exhausted());
        assertEquals(0, choices.advance(1));
        assertThrows(IllegalStateException.class, () -> choices.selected(1));
    }

    @Test
    void differentBudgetSplitsKeepTheSameFullEnumerationAndMatcherWork() {
        int[] oneCalls = { 0 };
        int[] manyCalls = { 0 };
        var one = budgetFixture(oneCalls);
        var many = budgetFixture(manyCalls);

        assertEquals(collect(one, 4, 1), collect(many, 4, 17));
        assertEquals(oneCalls[0], manyCalls[0]);
    }

    @Test
    void zeroRowsStillYieldOneEmptyCombination() {
        var choices = new SingleKeyInputChoices<String>(0, (row, key) -> {
            fail("An empty selection has no matcher visits");
            return false;
        });
        choices.seal();

        assertEquals(List.of(List.of()), collect(choices, 0, 1));
    }

    @Test
    void seededDomainsMatchIndependentPerRowListsAndTheirCartesianProduct() {
        var random = new Random(0x51a61eL);
        for (int sample = 0; sample < 500; sample++) {
            int rows = 1 + random.nextInt(5);
            boolean[][] allowed = new boolean[rows][4];
            String[] selectors = new String[rows];
            var domains = new LinkedHashMap<String, LinkedHashSet<Integer>>();
            var choices = new SingleKeyInputChoices<Integer>(rows, (row, key) -> allowed[row][key]);
            for (int row = 0; row < rows; row++) {
                for (int key = 0; key < 4; key++) {
                    allowed[row][key] = random.nextBoolean();
                }
                if (random.nextInt(4) != 0) {
                    selectors[row] = random.nextBoolean() ? "red" : "blue";
                    choices.require(row, selectors[row]);
                    domains.computeIfAbsent(selectors[row], ignored -> new LinkedHashSet<>());
                }
            }
            for (int addition = 0; addition < 16; addition++) {
                String selector = switch (random.nextInt(3)) {
                    case 0 -> "red";
                    case 1 -> "blue";
                    default -> "unused";
                };
                int key = random.nextInt(4);
                choices.add(selector, key);
                if (domains.containsKey(selector)) {
                    domains.get(selector).add(key);
                }
            }
            var expected = reference(selectors, domains, allowed);
            choices.seal();

            assertEquals(expected, collect(choices, rows, 1 + sample % 13), "sample=" + sample);
            assertEquals(domains.size(), choices.domainCount(), "domain sample=" + sample);
            int retained = domains.values().stream().mapToInt(Set::size).sum();
            assertEquals(retained, choices.retainedKeyCount(), "retention sample=" + sample);
        }
    }

    private record CollisionKey(int value) {

        @Override
        public int hashCode() {
            return 7;
        }
    }

    private static SingleKeyInputChoices<Integer> budgetFixture(int[] calls) {
        var choices = new SingleKeyInputChoices<Integer>(4, (row, key) -> {
            calls[0]++;
            return (row + key) % 3 != 0;
        });
        choices.require(0, "main");
        choices.require(2, "main");
        choices.require(3, "other");
        for (int key = 0; key < 5; key++) {
            choices.add("main", key);
            choices.add("other", 4 - key);
        }
        choices.seal();

        return choices;
    }

    private static <K> void finish(SingleKeyInputChoices<K> choices, int budget) {
        for (int visit = 0; visit < 100_000 && !choices.ready() && !choices.exhausted(); visit++) {
            int used = choices.advance(budget);
            assertTrue(used > 0 && used <= budget);
        }
        assertTrue(choices.ready() || choices.exhausted(), "Single-key selection did not finish its current step");
    }

    private static <K> List<List<K>> collect(SingleKeyInputChoices<K> choices, int rows, int budget) {
        var result = new ArrayList<List<K>>();
        for (int visit = 0; visit < 20_000; visit++) {
            finish(choices, budget);
            if (choices.exhausted()) {
                return result;
            }
            var selection = new ArrayList<K>();
            for (int row = 0; row < rows; row++) {
                selection.add(choices.selected(row));
            }
            result.add(selection);
            choices.beginNext();
        }
        fail("Single-key selection did not exhaust its finite product");

        return result;
    }

    private static List<List<Integer>> reference(String[] selectors, Map<String, LinkedHashSet<Integer>> domains, boolean[][] allowed) {
        var perRow = new ArrayList<List<Integer>>();
        for (int row = 0; row < selectors.length; row++) {
            if (selectors[row] == null) {
                perRow.add(null);
            } else {
                var keys = new ArrayList<Integer>();
                for (int key : domains.get(selectors[row])) {
                    if (allowed[row][key]) {
                        keys.add(key);
                    }
                }
                perRow.add(keys);
            }
        }
        var result = new ArrayList<List<Integer>>();
        product(perRow, 0, new ArrayList<>(), result);

        return result;
    }

    private static void product(List<List<Integer>> rows, int row, List<Integer> current, List<List<Integer>> result) {
        if (row == rows.size()) {
            result.add(new ArrayList<>(current));
            return;
        }
        var choices = rows.get(row);
        if (choices == null) {
            current.add(null);
            product(rows, row + 1, current, result);
            current.removeLast();
        } else {
            for (int key : choices) {
                current.add(key);
                product(rows, row + 1, current, result);
                current.removeLast();
            }
        }
    }
}
