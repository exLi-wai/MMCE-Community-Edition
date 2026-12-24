package com.lw.modularmachine.machine.recipe.search.index;

import com.lw.modularmachine.machine.recipe.search.ResourceSnapshot;

import org.junit.jupiter.api.Test;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class RequiredInputIndexSparseTest {

    @Test
    void largeInventoryIsProbedOnlyForDistinctAnchors() {
        var index = new RequiredInputIndex<>(
                List.of(
                        new RequiredInputIndex.RecipeInputs<>("missing", List.of(9999)),
                        new RequiredInputIndex.RecipeInputs<>("free", List.of()),
                        new RequiredInputIndex.RecipeInputs<>("a", List.of(7)),
                        new RequiredInputIndex.RecipeInputs<>("b", List.of(7))));
        var inventory = new CountingSet(IntStream.range(0, 4096).boxed().collect(Collectors.toSet()));
        assertEquals(3, index.candidateCount(inventory));
        assertArrayEquals(new int[] { 1, 2, 3 }, index.select(inventory, null).stream().toArray());
        assertEquals(0, inventory.iterations);
        assertEquals(4, inventory.probes);
        assertArrayEquals(new int[] { 1, 3 }, index.select(inventory, Set.of("free", "b")).stream().toArray());
        assertEquals(5, inventory.probes);
        assertTrue(index.select(inventory, Set.of()).isEmpty());
    }

    @Test
    void sparseInventoryUsesItsKeysAndLockedRecipesUseOneIdProbe() {
        var recipes = new ArrayList<RequiredInputIndex.RecipeInputs<Integer>>();
        for (int key = 0; key < 2048; key++) {
            recipes.add(new RequiredInputIndex.RecipeInputs<>("r" + key, List.of(key)));
        }
        var index = new RequiredInputIndex<>(recipes);
        var inventory = new CountingSet(Set.of(101));
        assertEquals(1, index.candidateCount(inventory));
        assertArrayEquals(new int[] { 101 }, index.select(inventory, null).stream().toArray());
        assertEquals(2, inventory.iterations);
        assertEquals(0, inventory.probes);
        assertTrue(index.select(inventory, Set.of("r102")).isEmpty());
        assertEquals(1, inventory.probes);
        assertEquals(2, inventory.iterations);
    }

    @Test
    void selectingFromCapturedSnapshotHashesOnlyAnchorKeys() {
        var counts = new HashMap<CountingKey, Long>();
        var keys = IntStream.range(0, 4096).mapToObj(CountingKey::new).toList();
        keys.forEach(key -> counts.put(key, 1L));
        var snapshot = new ResourceSnapshot<>(1, counts, List.of());
        var anchor = keys.get(7);
        var index = new RequiredInputIndex<>(List.of(new RequiredInputIndex.RecipeInputs<>("a", List.of(anchor))));
        keys.forEach(key -> key.hashCalls = 0);

        var query = new RequiredInputQuery<>(index, snapshot.inputs());
        assertArrayEquals(new int[] { 0 }, ResourceCandidateSelection.select(List.of(query), null).stream().toArray());
        assertTrue(anchor.hashCalls > 0);
        assertTrue(keys.stream().filter(key -> key != anchor).allMatch(key -> key.hashCalls == 0));
    }

    @Test
    void queriesKeepTheirOwnSnapshotOfMutableInputs() {
        var index = new RequiredInputIndex<>(List.of(new RequiredInputIndex.RecipeInputs<>("a", List.of(7))));
        var mutableMap = new HashMap<Integer, Long>();
        mutableMap.put(7, 1L);
        var mutableSet = new HashSet<>(mutableMap.keySet());
        var fromMap = new RequiredInputQuery<>(index, mutableMap);
        var fromSet = new RequiredInputQuery<>(index, mutableSet);
        mutableMap.clear();
        mutableSet.clear();
        assertEquals(1, fromMap.candidateCount());
        assertEquals(1, fromSet.candidateCount());
    }

    @Test
    void primitivePostingsMatchTheReferenceAnchorQueryAcrossSparseSnapshots() {
        var recipes = new ArrayList<RequiredInputIndex.RecipeInputs<Integer>>();
        var random = new Random(0x5EEDL);
        for (int rank = 0; rank < 1024; rank++) {
            var keys = new LinkedHashSet<Integer>();
            int count = random.nextInt(5);
            for (int index = 0; index < count; index++) {
                keys.add(random.nextInt(256));
            }
            recipes.add(new RequiredInputIndex.RecipeInputs<>("r" + rank, List.copyOf(keys)));
        }
        var index = new RequiredInputIndex<>(recipes);

        for (int attempt = 0; attempt < 100; attempt++) {
            var available = new HashSet<Integer>();
            for (int key = 0; key < 256; key++) {
                if (random.nextBoolean()) {
                    available.add(key);
                }
            }
            Set<String> allowed = attempt % 3 == 0 ? IntStream.range(0, 1024).filter(rank -> random.nextInt(4) == 0)
                    .mapToObj(rank -> "r" + rank).collect(Collectors.toSet()) : null;
            var expected = new BitSet();
            var expectedAll = new BitSet();
            for (int rank = 0; rank < recipes.size(); rank++) {
                var anchor = index.anchorKey(rank);
                if (anchor == null || available.contains(anchor)) {
                    expectedAll.set(rank);
                    if (allowed == null || allowed.contains("r" + rank)) {
                        expected.set(rank);
                    }
                }
            }

            var actual = index.select(available, allowed);

            assertEquals(expected, actual);
            assertEquals(expectedAll.cardinality(), index.candidateCount(available));
        }
    }

    @Test
    void postingCandidateCursorResumesAndReturnsStableRanks() {
        var index = new RequiredInputIndex<>(List.of(
                new RequiredInputIndex.RecipeInputs<>("unanchored", List.of()),
                new RequiredInputIndex.RecipeInputs<>("a", List.of(1)),
                new RequiredInputIndex.RecipeInputs<>("b", List.of(2)),
                new RequiredInputIndex.RecipeInputs<>("a2", List.of(1))));
        var cursor = index.candidateRanks(Set.of(1), Set.of("a2", "unanchored", "b"), 4);
        int totalWork = 0;
        while (!cursor.complete()) {
            int used = cursor.advance(1);
            assertTrue(used <= 1);
            totalWork += used;
        }
        assertEquals(List.of(0, 3), List.of(cursor.nextRank(), cursor.nextRank()));
        assertEquals(-1, cursor.nextRank());
        assertEquals(4, totalWork);
    }

    @Test
    void postingCursorReadsAvailableKeysOnlyWithinItsBudget() {
        var recipes = new ArrayList<RequiredInputIndex.RecipeInputs<Integer>>();
        for (int key = 0; key < 1024; key++) {
            recipes.add(new RequiredInputIndex.RecipeInputs<>("r" + key, List.of(key)));
        }
        var index = new RequiredInputIndex<>(recipes);
        var inventory = new CountingSet(IntStream.range(0, 1024).boxed().collect(Collectors.toSet()));
        var cursor = index.candidateRanks(inventory, null, recipes.size());

        assertEquals(0, inventory.iterated);
        assertEquals(1, cursor.advance(1));
        assertEquals(1, inventory.iterated);
    }

    @Test
    void groupedNecessaryConditionsUseAndBetweenRowsAndOrWithinEachRow() {
        var index = RequiredInputIndex.grouped(List.of(
                new RequiredInputIndex.RecipeInputGroups<>("tagged", List.of(List.of("a", "b"), List.of("c", "d"))),
                new RequiredInputIndex.RecipeInputGroups<>("exact", List.of(List.of("a"))),
                new RequiredInputIndex.RecipeInputGroups<>("free", List.of())));
        var available = Set.of("b", "d");
        var cursor = index.candidateRanks(available, null, 3);

        while (!cursor.complete()) {
            assertTrue(cursor.advance(1) <= 1);
        }

        assertEquals(List.of(0, 2), List.of(cursor.nextRank(), cursor.nextRank()));
        assertEquals(-1, cursor.nextRank());
        assertTrue(index.matchesRequiredConditions(0, available));
        assertFalse(index.matchesRequiredConditions(1, available));
        assertTrue(index.matchesRequiredConditions(2, available));
    }

    @Test
    void unanchoredCandidatesConsumeBudgetBeforeTheyCanBeReturned() {
        var index = new RequiredInputIndex<>(List.of(
                new RequiredInputIndex.RecipeInputs<>("empty_a", List.of()),
                new RequiredInputIndex.RecipeInputs<>("empty_b", List.of())));
        var cursor = index.candidateRanks(Set.of(), null, 2);

        assertEquals(0, cursor.advance(0));
        assertFalse(cursor.complete());
        assertEquals(1, cursor.advance(1));
        assertFalse(cursor.complete());
        assertEquals(1, cursor.advance(1));
        assertTrue(cursor.complete());
        assertEquals(0, cursor.nextRank());
        assertEquals(1, cursor.nextRank());
        assertEquals(-1, cursor.nextRank());
    }

    private static final class CountingKey {

        private final int value;
        private int hashCalls;

        CountingKey(int value) {
            this.value = value;
        }

        @Override
        public int hashCode() {
            hashCalls++;
            return value;
        }
    }

    private static final class CountingSet extends AbstractSet<Integer> {

        private final Set<Integer> keys;
        int iterations, iterated, probes;

        CountingSet(Set<Integer> keys) {
            this.keys = keys;
        }

        @Override
        public Iterator<Integer> iterator() {
            iterations++;
            var iterator = keys.iterator();
            return new Iterator<>() {

                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                @Override
                public Integer next() {
                    iterated++;
                    return iterator.next();
                }
            };
        }

        @Override
        public boolean contains(Object value) {
            probes++;
            return keys.contains(value);
        }

        @Override
        public int size() {
            return keys.size();
        }
    }
}
