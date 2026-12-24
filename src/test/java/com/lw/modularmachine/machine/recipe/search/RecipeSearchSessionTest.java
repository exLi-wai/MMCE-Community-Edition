package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Progress;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.PublicationCost;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class RecipeSearchSessionTest {

    private static final ResourceLocation REQUEST = ResourceLocation.withDefaultNamespace("request");

    @Test
    void unanchoredResourcesShareOnlyTheImmutableRankIndex() {
        var low = new RecipeCandidate<String>("low", 0, List.of(), List.of());
        var high = new RecipeCandidate<>("high", 1, List.of(new RecipeCandidate.Input<>("iron", 1)), List.of());
        var recipes = new CompiledRecipeSet<>(List.of(low, high));
        var query = recipes.unanchoredInputs();
        assertSame(query, recipes.unanchoredInputs());
        assertFalse(query.hasAnchors());
        assertTrue(recipes.inputIndex().hasAnchors());
        var all = query.candidateRanks(null, 2);
        var locked = query.candidateRanks(Set.of("low"), 2);
        assertEquals(1, all.advance(1));
        assertEquals(2, locked.advance(2));
        assertFalse(all.complete());
        assertEquals(1, locked.nextRank());
        assertEquals(-1, locked.nextRank());
        assertEquals(1, all.advance(1));
        assertEquals(0, all.nextRank());
        assertEquals(1, all.nextRank());
    }

    @Test
    void proofEndAndExpiryDetachObserversOnceIncludingReentrantCleanup() {
        var proof = new RecipeSearchResource.ReplenishmentProof();
        var detached = new AtomicInteger();
        var observer = new Object();
        proof.onInvalidation(observer, () -> {
            detached.incrementAndGet();
            proof.invalidate();
        });
        proof.onInvalidation(observer, () -> fail("One observer cannot own duplicate cleanup"));
        long[] now = { 7 };
        proof.observeExpiry(7, () -> now[0]);
        assertTrue(proof.current());
        assertEquals(0, detached.get());
        now[0]++;
        assertFalse(proof.current());
        assertEquals(1, detached.get());
        proof.invalidate();
        assertEquals(1, detached.get());
        proof.onInvalidation(new Object(), detached::incrementAndGet);
        assertEquals(2, detached.get());
        assertEquals(
                Status.REJECTED,
                proof.publishOne(REQUEST, 1, 1, new PublicationCost(1), () -> true, guard -> fail()).status());
    }

    @Test
    void connectedReplacementSourceRejectsPublicationBeforeAnyRequest() {
        var proof = new RecipeSearchResource.ReplenishmentProof();
        var original = new Object();
        Object[] source = { original };
        proof.observeConnection(new Object(), true, () -> true, () -> source[0] == original);
        source[0] = new Object();
        assertEquals(
                Status.REJECTED,
                proof.publishOne(REQUEST, 2, 2, new PublicationCost(1), () -> true, guard -> fail()).status());
    }

    @Test
    void unwatchedReplenishmentReadsMustFitThePublishingVisit() {
        var proof = new RecipeSearchResource.ReplenishmentProof();
        var reads = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            proof.addLiveCheck(() -> {
                reads.incrementAndGet();
                return true;
            });
        }
        var publicationCost = new PublicationCost(1);
        assertEquals(
                new Progress(Status.REJECTED, 0),
                proof.publishOne(REQUEST, 1, 1, publicationCost, () -> true, guard -> fail()));
        assertEquals(
                new Progress(Status.PENDING, 0),
                proof.publishOne(REQUEST, 1, 4, publicationCost, () -> true, guard -> fail()));
        assertEquals(0, reads.get());
        assertEquals(
                new Progress(Status.REJECTED, 1),
                proof.publishOne(REQUEST, 4, 4, publicationCost, () -> reads.get() == 0, guard -> fail()));
        assertEquals(new Progress(Status.READY, 4), proof.publishOne(REQUEST, 4, 4, publicationCost, () -> true, guard -> {
            assertTrue(guard.getAsBoolean());
            return new Progress(Status.READY, 1);
        }));
        assertEquals(4, reads.get());
    }

    @Test
    void severalKeysAtOneHatchShareOneFinalConnectionRead() {
        var proof = new RecipeSearchResource.ReplenishmentProof();
        var reads = new AtomicInteger();
        var hatch = new Object();
        for (int key = 0; key < 3; key++) {
            proof.observeConnection(hatch, true, () -> reads.incrementAndGet() > 0);
        }
        var publicationCost = new PublicationCost(1);
        assertEquals(new Progress(Status.READY, 2), proof.publishOne(REQUEST, 2, 2, publicationCost, () -> true, guard -> {
            assertTrue(guard.getAsBoolean());
            return new Progress(Status.READY, 1);
        }));
        assertEquals(1, reads.get());
        proof.observeConnection(hatch, false, () -> false);
        assertEquals(
                new Progress(Status.REJECTED, 0),
                proof.publishOne(REQUEST, 2, 2, publicationCost, () -> true, guard -> fail()));
    }

    @Test
    void connectionProofKeepsFalseObservationsAndDistinctEqualSources() {
        var proof = new RecipeSearchResource.ReplenishmentProof();
        var disconnected = new String("equal-source");
        var connected = new String("equal-source");
        var reads = new AtomicInteger();
        proof.observeConnection(disconnected, false, () -> {
            reads.incrementAndGet();
            return false;
        });
        proof.observeConnection(disconnected, false, () -> fail("A repeated false observation must share its check"));
        proof.observeConnection(connected, true, () -> {
            reads.incrementAndGet();
            return true;
        });
        assertEquals(
                new Progress(Status.READY, 3),
                proof.publishOne(REQUEST, 3, 3, new PublicationCost(1), () -> true, guard -> new Progress(Status.READY, 1)));
        assertEquals(2, reads.get());
        proof.observeConnection(disconnected, true, () -> true);
        assertFalse(proof.current());
    }

    @Test
    void publicationStepMustFitAlongsideItsProofChecks() {
        var proof = new RecipeSearchResource.ReplenishmentProof();
        var reads = new AtomicInteger();
        var publications = new AtomicInteger();
        proof.addLiveCheck(() -> {
            reads.incrementAndGet();
            return true;
        });
        Function<BooleanSupplier, Progress> publish = guard -> {
            publications.incrementAndGet();
            assertTrue(guard.getAsBoolean());
            return new Progress(Status.READY, 1);
        };

        var publicationCost = new PublicationCost(1);
        assertEquals(
                new Progress(Status.REJECTED, 0),
                proof.publishOne(REQUEST, 1, 1, publicationCost, () -> true, publish));
        assertEquals(
                new Progress(Status.PENDING, 0),
                proof.publishOne(REQUEST, 1, 2, publicationCost, () -> true, publish));
        assertEquals(0, reads.get());
        assertEquals(0, publications.get());
        assertEquals(new Progress(Status.READY, 2), proof.publishOne(REQUEST, 2, 2, publicationCost, () -> true, publish));
        assertEquals(1, reads.get());
        assertEquals(1, publications.get());
    }

    @Test
    void sharedDeficitCreditChecksEveryKeyWhileUnsharedProofChecksOnlyPublishedKey() {
        var firstKey = ResourceLocation.parse("test:first");
        var secondKey = ResourceLocation.parse("test:second");
        var firstReads = new AtomicInteger();
        var secondReads = new AtomicInteger();
        var publicationCost = new PublicationCost(1);
        Function<BooleanSupplier, Progress> publish = guard -> {
            assertTrue(guard.getAsBoolean());
            return new Progress(Status.READY, 1);
        };

        var scoped = new RecipeSearchResource.ReplenishmentProof();
        scoped.observeDeficit(firstKey, () -> {
            firstReads.incrementAndGet();
            return true;
        });
        scoped.observeDeficit(secondKey, () -> {
            secondReads.incrementAndGet();
            return true;
        });
        assertEquals(
                new Progress(Status.READY, 2),
                scoped.publishOne(firstKey, 2, 2, publicationCost, () -> true, publish));
        assertEquals(1, firstReads.get());
        assertEquals(0, secondReads.get());

        var shared = new RecipeSearchResource.ReplenishmentProof();
        var allFirstReads = new AtomicInteger();
        var allSecondReads = new AtomicInteger();
        shared.observeDeficit(firstKey, () -> {
            allFirstReads.incrementAndGet();
            return true;
        });
        shared.observeDeficit(secondKey, () -> {
            allSecondReads.incrementAndGet();
            return true;
        });
        shared.shareDeficitCredit();
        assertEquals(
                new Progress(Status.READY, 3),
                shared.publishOne(firstKey, 3, 3, publicationCost, () -> true, publish));
        assertEquals(1, allFirstReads.get());
        assertEquals(1, allSecondReads.get());
    }

    @Test
    void proofExpiryIsInclusiveAndDeadlineStopsBeforePublication() {
        var proof = new RecipeSearchResource.ReplenishmentProof();
        var reads = new AtomicInteger();
        var gameTime = new AtomicLong(10);
        var hatch = new Object();
        proof.observeExpiry(10, gameTime::get);
        proof.addLiveCheck(() -> {
            reads.incrementAndGet();
            gameTime.set(11);
            return true;
        });
        var publications = new AtomicInteger();
        Function<BooleanSupplier, Progress> publish = guard -> {
            publications.incrementAndGet();
            return new Progress(Status.READY, 1);
        };

        assertEquals(
                new Progress(Status.REJECTED, 1),
                proof.publishOne(REQUEST, 2, 2, new PublicationCost(1), () -> true, publish));
        assertEquals(1, reads.get());
        assertEquals(0, publications.get());

        var boundary = new RecipeSearchResource.ReplenishmentProof();
        boundary.observeExpiry(10, () -> 10);
        assertTrue(boundary.current(), "A proof remains current at its inclusive expiry tick");
        boundary.observeConnection(hatch, true, () -> true);
        assertEquals(
                new Progress(Status.READY, 2),
                boundary.publishOne(REQUEST, 2, 2, new PublicationCost(1), () -> true, guard -> {
                    assertTrue(guard.getAsBoolean());
                    return new Progress(Status.READY, 1);
                }));
    }

    private static RecipeCandidate<String> recipe(String id, int priority, String output, long count) {
        return new RecipeCandidate<>(
                id,
                priority,
                List.of(new RecipeCandidate.Input<>("dirt", 1)),
                List.of(new RecipeCandidate.Output<>(output, count)));
    }

    @Test
    void lockAndGroupLimitsAlsoApplyToUnindexedSearchExtensions() {
        var recipes = new CompiledRecipeSet<ItemResourceKey>(
                List.of(
                        new RecipeCandidate<>("a", 4, List.of(), List.of()),
                        new RecipeCandidate<>("b", 3, List.of(), List.of()),
                        new RecipeCandidate<>("c", 2, List.of(), List.of()),
                        new RecipeCandidate<>("d", 1, List.of(), List.of())));
        var fallback = new BitSet();
        fallback.set(0, recipes.size());
        var extensions = new RecipeSearchExtensionRegistry.Suite(List.of(), fallback, fallback, false);
        var locked = new RecipeCatalog.CandidateFilter(recipes, extensions, Set.of("b", "missing"));
        var lockedQuery = new RecipeCatalog.CandidateQuery(recipes, List.of(), locked, recipes.size(), null);
        while (!lockedQuery.complete()) {
            lockedQuery.advance(1);
        }
        assertEquals(List.of("b"), lockedQuery.candidates().stream().map(RecipeCandidate::id).toList());
        assertEquals(recipes.rankOf("b"), locked.firstRank);

        var allowed = new RecipeCatalog.CandidateFilter(recipes, extensions, Set.of("a", "b", "d"));
        var rejectedInFirstGroup = new BitSet();
        rejectedInFirstGroup.set(recipes.rankOf("a"));
        var limited = new RecipeCatalog.CandidateQuery(
                recipes,
                List.of(),
                allowed,
                recipes.rankOf("c"),
                rejectedInFirstGroup);
        while (!limited.complete()) {
            limited.advance(1);
        }
        assertEquals(List.of("b"), limited.candidates().stream().map(RecipeCandidate::id).toList());
    }

    @Test
    void indexedInputExtensionsDoNotGetReaddedToTheUnindexedFallback() {
        var recipes = new CompiledRecipeSet<ItemResourceKey>(
                List.of(
                        new RecipeCandidate<>("known", 2, List.of(), List.of()),
                        new RecipeCandidate<>("unknown", 1, List.of(), List.of())));
        var fallback = new BitSet();
        fallback.set(1);
        var extensions = new RecipeSearchExtensionRegistry.Suite(List.of(), fallback, fallback, false);
        var filter = new RecipeCatalog.CandidateFilter(recipes, extensions, null);
        var index = new RequiredInputIndex<>(
                List.of(
                        new RequiredInputIndex.RecipeInputs<>("known", List.of("present")),
                        new RequiredInputIndex.RecipeInputs<>("unknown", List.of())));
        var query = new RecipeCatalog.CandidateQuery(
                recipes,
                List.of(new RequiredInputQuery<>(index, Set.of("present"))),
                filter,
                recipes.size(),
                null);
        while (!query.complete()) {
            query.advance(1);
        }

        assertEquals(
                List.of("known", "unknown"),
                query.candidates().stream().map(RecipeCandidate::id).toList(),
                "An extension without a proven condition remains an unanchored candidate");
    }

    @Test
    void candidateRankFilteringAndMaterializationBothRespectTheSearchBudget() {
        int count = 128;
        var candidates = new ArrayList<RecipeCandidate<ItemResourceKey>>(count);
        for (int rank = 0; rank < count; rank++) {
            candidates.add(new RecipeCandidate<>("recipe_" + rank, count - rank, List.of(), List.of()));
        }
        var recipes = new CompiledRecipeSet<>(candidates);
        var extensions = new RecipeSearchExtensionRegistry.Suite(List.of(), new BitSet(), new BitSet(), false);
        var filter = new RecipeCatalog.CandidateFilter(recipes, extensions, null);
        var inputs = candidates.stream()
                .map(candidate -> new RequiredInputIndex.RecipeInputs<String>(candidate.id(), List.of())).toList();
        var index = new RequiredInputIndex<>(inputs);
        var inputQuery = new RequiredInputQuery<>(index, Set.of());
        var query = new RecipeCatalog.CandidateQuery(recipes, List.of(inputQuery), filter, count, null);

        int visits = 0;
        int work = 0;
        while (!query.complete()) {
            int used = query.advance(1);
            assertTrue(used <= 1);
            work += used;
            assertTrue(++visits < count * 4, "Candidate query did not make bounded progress");
        }

        assertTrue(work >= count * 3, "Candidate filtering skipped budgeted result materialization: " + work);
        assertEquals(count, query.candidates().size());
        assertEquals("recipe_0", query.candidates().getFirst().id());
        assertEquals(0, query.advance(1));
    }

    @Test
    void conservativeFallbackCannotBypassOtherSafeNecessaryConditions() {
        var candidates = List.of(
                new RecipeCandidate<ItemResourceKey>("rank_0", 4, List.of(), List.of()),
                new RecipeCandidate<ItemResourceKey>("rank_1", 3, List.of(), List.of()),
                new RecipeCandidate<ItemResourceKey>("rank_2", 2, List.of(), List.of()),
                new RecipeCandidate<ItemResourceKey>("rank_3", 1, List.of(), List.of()));
        var recipes = new CompiledRecipeSet<>(candidates);
        var fallback = new BitSet();
        fallback.set(1);
        fallback.set(3);
        var extensions = new RecipeSearchExtensionRegistry.Suite(List.of(), new BitSet(), fallback, false);
        var filter = new RecipeCatalog.CandidateFilter(recipes, extensions, null);
        var index = new RequiredInputIndex<>(
                List.of(
                        new RequiredInputIndex.RecipeInputs<>("rank_0", List.of("present")),
                        new RequiredInputIndex.RecipeInputs<>("rank_1", List.of("missing")),
                        new RequiredInputIndex.RecipeInputs<>("rank_2", List.of("present")),
                        new RequiredInputIndex.RecipeInputs<>("rank_3", List.of("missing"))));
        var inputQuery = new RequiredInputQuery<>(index, Set.of("present"));
        var query = new RecipeCatalog.CandidateQuery(recipes, List.of(inputQuery), filter, recipes.size(), null);

        int work = 0;
        while (!query.complete()) {
            int used = query.advance(1);
            assertTrue(used <= 1);
            work += used;
        }

        assertTrue(work >= 4);
        assertEquals(
                List.of("rank_0", "rank_2"),
                query.candidates().stream().map(RecipeCandidate::id).toList(),
                "Unknown extension proof must not bypass another sound resource condition");
    }

    @Test
    void oneUnitSlicesResumeTheSameSearchAndReturnTheOneShotPlan() {
        var candidates = new CompiledRecipeSet<>(List.of(recipe("a", 10, "a", 2), recipe("b", 1, "b", 1)));
        var snapshot = new ResourceSnapshot<>(
                4,
                Map.of("dirt", 1L),
                List.of(new ResourceSnapshot.OutputSlot<>("b", 63, 64)));
        var whole = RecipePlanner.prepare(snapshot, candidates).advance(1000);
        var sliced = RecipePlanner.prepare(snapshot, candidates);
        RecipePlanner.SearchResult<String> result;
        int calls = 0;
        do {
            result = sliced.advance(1);
            assertTrue(result.workUsed() <= 1);
            assertTrue(++calls < 1000, "Session restarted instead of progressing");
        } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
        assertEquals(whole.plan(), result.plan());
        assertEquals("b", result.plan().orElseThrow().candidate().id());
        assertEquals(whole.workUsed(), sliced.totalWork());
        assertEquals(0, sliced.advance(1000).workUsed());
        assertEquals(result.plan(), sliced.advance(1).plan());
    }

    @Test
    void zeroBudgetDoesNoWorkAndCannotSkipAHigherPriorityCandidate() {
        var session = RecipePlanner.prepare(
                new ResourceSnapshot<>(0, Map.of("dirt", 1L), List.of(new ResourceSnapshot.OutputSlot<String>(null, 0, 64))),
                new CompiledRecipeSet<>(List.of(recipe("high", 10, "a", 1), recipe("low", 0, "b", 1))));
        assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, session.advance(0).status());
        assertEquals(0, session.totalWork());
        assertThrows(IllegalArgumentException.class, () -> session.advance(-1));
        assertEquals("high", session.advance(1000).plan().orElseThrow().candidate().id());
    }

    @Test
    void unusableFilteredSlotsAreSkippedWithoutRejectingALaterUsableSlot() {
        var snapshot = new ResourceSnapshot<>(
                0,
                Map.of("dirt", 1L),
                List.of(
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 64, Map.of("unrelated", 64L)),
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 64, Map.of("a", 1L))));
        var plan = RecipePlanner.select(snapshot, List.of(recipe("a", 0, "a", 1))).orElseThrow();
        assertEquals(1, plan.insertions().getFirst().slot());
    }

    @Test
    void perKeyStackLimitsApplyToEmptyAndExistingSlots() {
        var candidate = recipe("pearls", 0, "pearl", 17);
        var one = new ResourceSnapshot<>(
                0,
                Map.of("dirt", 1L),
                List.of(new ResourceSnapshot.OutputSlot<String>(null, 0, 64, Map.of("pearl", 16L))));
        assertTrue(RecipePlanner.select(one, List.of(candidate)).isEmpty());
        var two = new ResourceSnapshot<>(
                0,
                Map.of("dirt", 1L),
                List.of(
                        new ResourceSnapshot.OutputSlot<>("pearl", 15, 64, Map.of("pearl", 16L)),
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 64, Map.of("pearl", 16L))));
        assertEquals(
                List.of(1L, 16L),
                RecipePlanner.select(two, List.of(candidate)).orElseThrow().insertions().stream()
                        .map(RecipePlan.Insertion::count).toList());
    }

    @Test
    void perKeyRestrictionsStillBacktrackForAnExactAssignment() {
        var candidate = new RecipeCandidate<>(
                "pair",
                0,
                List.of(new RecipeCandidate.Input<>("dirt", 1)),
                List.of(new RecipeCandidate.Output<>("a", 1), new RecipeCandidate.Output<>("b", 1)));
        var snapshot = new ResourceSnapshot<>(
                0,
                Map.of("dirt", 1L),
                List.of(
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 1, Map.of("a", 1L, "b", 1L)),
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 1, Map.of("a", 1L))));
        var plan = RecipePlanner.select(snapshot, List.of(candidate)).orElseThrow();
        assertEquals("b", plan.insertions().stream().filter(i -> i.slot() == 0).findFirst().orElseThrow().key());
    }

    @Test
    void compilationRejectsDuplicateIdsAndInputOrOutputOverflow() {
        var one = recipe("same", 1, "a", 1);
        assertThrows(IllegalArgumentException.class, () -> new CompiledRecipeSet<>(List.of(one, one)));
        var bad = new RecipeCandidate<>(
                "overflow",
                0,
                List.of(new RecipeCandidate.Input<>("dirt", 1)),
                List.of(new RecipeCandidate.Output<>("a", Long.MAX_VALUE), new RecipeCandidate.Output<>("a", 1)));
        assertThrows(IllegalArgumentException.class, () -> new CompiledRecipeSet<>(List.of(bad)));
    }

    @Test
    void reusableCatalogAndDefensiveSnapshotDoNotFollowMutableSourceCollections() {
        var input = new HashMap<>(Map.of("dirt", 1L));
        var outputs = new ArrayList<>(List.of(new ResourceSnapshot.OutputSlot<String>(null, 0, 64)));
        var source = new ArrayList<>(List.of(recipe("a", 1, "a", 1)));
        var catalog = new CompiledRecipeSet<>(source);
        var snapshot = new ResourceSnapshot<>(0, input, outputs);
        input.clear();
        outputs.clear();
        source.clear();
        assertEquals("a", RecipePlanner.prepare(snapshot, catalog).advance(1000).plan().orElseThrow().candidate().id());
        assertEquals("a", RecipePlanner.prepare(snapshot, catalog).advance(1000).plan().orElseThrow().candidate().id());
        assertThrows(UnsupportedOperationException.class, () -> catalog.outputKeys().clear());
    }

    @Test
    void outputSlotsShareTheirCapacityPolicyWithoutQueryingEveryProductDuringCapture() {
        var queries = new AtomicInteger();
        ResourceSnapshot.SlotLimit<String> policy = (key, capacity) -> {
            queries.incrementAndGet();
            return key.equals("product") ? 1 : 0;
        };
        var slots = new ArrayList<ResourceSnapshot.OutputSlot<String>>();
        for (int index = 0; index < 100; index++) {
            slots.add(new ResourceSnapshot.OutputSlot<>(null, 0, 64, policy));
        }
        var snapshot = new ResourceSnapshot<>(1, Map.of(), slots);
        assertEquals(0, queries.get());
        assertEquals(1, snapshot.outputs().getFirst().capacityFor("product"));
        assertEquals(0, snapshot.outputs().getLast().capacityFor("other"));
        assertEquals(2, queries.get());
    }

    @Test
    void largeSnapshotsReachTheLastSlotAndEmptyCatalogIsAProvenNoMatch() {
        var slots = new ArrayList<>(Collections.nCopies(8192, new ResourceSnapshot.OutputSlot<>("full", 64, 64)));
        slots.add(new ResourceSnapshot.OutputSlot<>(null, 0, 64));
        var inputs = new HashMap<String, Long>();
        for (int i = 0; i < 65536; i++) {
            inputs.put("unrelated" + i, 1L);
        }
        inputs.put("dirt", 1L);
        var session = RecipePlanner
                .prepare(new ResourceSnapshot<>(0, inputs, slots), new CompiledRecipeSet<>(List.of(recipe("a", 0, "a", 1))));
        assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, session.advance(64).status());
        assertEquals(RecipePlanner.Status.SELECTED, session.advance(100000).status());
        var empty = new CompiledRecipeSet<String>(List.of());
        assertEquals(
                RecipePlanner.Status.NO_MATCH,
                RecipePlanner.prepare(new ResourceSnapshot<String>(0, Map.of(), List.of()), empty).advance(0).status());
    }

    @Test
    void largeCatalogKeepsPriorityIdOrderAndDuplicateValidation() {
        var recipes = new ArrayList<RecipeCandidate<String>>();
        for (int i = 4096; i >= 0; i--) {
            recipes.add(new RecipeCandidate<>("id_" + i, i == 4096 ? 1 : 0, List.of(), List.of()));
        }
        var set = new CompiledRecipeSet<>(recipes);
        assertEquals(4097, set.size());
        assertEquals("id_4096", set.candidates().getFirst().id());
        assertEquals("id_0", set.candidates().get(1).id());
        assertEquals("id_999", set.candidates().getLast().id());
        recipes.add(recipes.getLast());
        assertThrows(IllegalArgumentException.class, () -> new CompiledRecipeSet<>(recipes));
    }
}
