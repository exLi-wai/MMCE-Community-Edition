package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;

import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectList;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class RecipePlannerTest {

    @Test
    void ownedSnapshotQueriesDoNotEnumerateInputsAndEntriesRemainReadOnly() {
        int[] enumerations = { 0 };
        var inputs = new Object2LongOpenHashMap<String>() {

            @Override
            public Object2LongMap.FastEntrySet<String> object2LongEntrySet() {
                enumerations[0]++;
                return super.object2LongEntrySet();
            }
        };
        for (int index = 0; index < 1024; index++) {
            inputs.put("input_" + index, index + 1L);
        }
        var snapshot = ResourceSnapshot.takeOwnership(1, inputs, List.of());
        assertEquals(1024, snapshot.inputs().size());
        assertTrue(snapshot.inputs().containsKey("input_1023"));
        assertEquals(1024L, snapshot.inputs().get("input_1023"));
        assertEquals(1024, snapshot.inputCount("input_1023"));
        assertEquals(0, snapshot.inputCount("missing"));
        assertNull(snapshot.inputs().get("missing"));
        assertEquals(1024, snapshot.inputs().keySet().size());
        assertEquals(0, enumerations[0], "Point queries must not scan the captured inventory");
        assertThrows(UnsupportedOperationException.class, () -> snapshot.inputs().put("other", 1L));
        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.inputs().entrySet().iterator().next().setValue(2L));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.inputs().keySet().remove("input_0"));
        assertEquals(1, snapshot.inputCount("input_0"));
    }

    @Test
    void completedWitnessMaterializesPerWorkAndSurvivesCandidateRejection() {
        int[] capacityCalls = { 0 };
        ResourceSnapshot.SlotLimit<String> limits = (key, capacity) -> {
            capacityCalls[0]++;
            return capacity;
        };
        var inputs = new LinkedHashMap<String, Long>();
        var requirements = new ArrayList<RecipeCandidate.Input<String>>();
        var slots = new ArrayList<ResourceSnapshot.OutputSlot<String>>();
        for (int index = 0; index < 65; index++) {
            inputs.put("input_" + index, 1L);
            requirements.add(new RecipeCandidate.Input<>("input_" + index, 1));
            slots.add(new ResourceSnapshot.OutputSlot<>("output", 1, 2, limits));
        }
        var outputs = List.of(new RecipeCandidate.Output<>("output", 65));
        var high = new RecipeCandidate<>("high", 10, requirements, outputs);
        var low = new RecipeCandidate<>("low", 0, requirements, outputs);
        var snapshot = new ResourceSnapshot<>(17, inputs, slots);
        var session = RecipePlanner.prepare(snapshot, new CompiledRecipeSet<>(List.of(low, high)));
        RecipePlanner.SearchResult<String> result;
        long lastCapacityWork = -1;
        int visits = 0;
        do {
            long work = session.totalWork();
            int calls = capacityCalls[0];
            var paused = session.advance(0);
            assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, paused.status());
            assertTrue(paused.plan().isEmpty(), "An unfinished witness escaped before ownership transfer");
            assertEquals(0, paused.workUsed());
            assertEquals(work, session.totalWork());
            assertEquals(calls, capacityCalls[0]);
            result = session.advance(1);
            assertEquals(1, result.workUsed());
            assertTrue(capacityCalls[0] - calls <= 1);
            if (capacityCalls[0] != calls) {
                lastCapacityWork = session.totalWork();
            }
            assertTrue(++visits < 1000);
        } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
        assertEquals(RecipePlanner.Status.SELECTED, result.status());
        assertEquals(65, capacityCalls[0]);
        assertTrue(
                lastCapacityWork >= 0 && session.totalWork() - lastCapacityWork >= 65,
                "The final 65-entry witness was copied and selected inside one remaining work");
        var first = result.plan().orElseThrow();
        assertEquals("high", first.candidate().id());
        assertEquals(inputs, first.consumed());
        assertEquals(17, first.sourceRevision());
        var savedInsertions = List.copyOf(first.insertions());
        assertEquals(65, savedInsertions.size());
        for (int slot = 0; slot < 65; slot++) {
            assertEquals(new RecipePlan.Insertion<>(slot, "output", 1), savedInsertions.get(slot));
        }
        assertThrows(UnsupportedOperationException.class, () -> first.consumed().put("input_0", 2L));
        assertThrows(UnsupportedOperationException.class, () -> first.consumed().entrySet().iterator().next().setValue(2L));
        assertThrows(
                UnsupportedOperationException.class,
                () -> first.insertions().set(0, new RecipePlan.Insertion<>(0, "changed", 1)));
        var primitiveInsertions = (ObjectList<RecipePlan.Insertion<String>>) first.insertions();
        assertThrows(UnsupportedOperationException.class, () -> primitiveInsertions.size(0));
        assertThrows(UnsupportedOperationException.class, () -> primitiveInsertions.subList(0, 1).size(0));
        assertSame(first, session.advance(0).plan().orElseThrow());
        session.rejectSelected();
        assertTrue(session.advance(0).plan().isEmpty());
        var second = session.advance(10_000).plan().orElseThrow();
        assertEquals("low", second.candidate().id());
        assertEquals(savedInsertions, first.insertions(), "Resuming the session changed a previously returned plan");
        assertEquals(inputs, first.consumed());
        assertEquals(savedInsertions, second.insertions());
        assertTrue(snapshot.outputs().stream().allMatch(slot -> slot.count() == 1));
    }

    @Test
    void publicPlanConstructionStillCopiesAndValidatesCallerValues() {
        var candidate = recipe("public_plan", 0, "input", 1, "output");
        var consumed = new LinkedHashMap<String, Long>();
        consumed.put("input", 1L);
        var insertions = new ArrayList<RecipePlan.Insertion<String>>();
        insertions.add(new RecipePlan.Insertion<>(0, "output", 1));
        var plan = new RecipePlan<>(3, candidate, consumed, insertions);
        consumed.put("input", 2L);
        insertions.clear();
        assertEquals(Map.of("input", 1L), plan.consumed());
        assertEquals(List.of(new RecipePlan.Insertion<>(0, "output", 1)), plan.insertions());
        assertThrows(IllegalArgumentException.class, () -> new RecipePlan<>(3, candidate, Map.of("input", 0L), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new RecipePlan<>(3, candidate, Map.of(" ", 1L), List.of()));
        assertThrows(NullPointerException.class, () -> new RecipePlan<>(3, candidate, Map.of(), null));
    }

    @Test
    void emptySlotKeyCapacityChecksConsumeAtMostOneProbePerWork() {
        var candidate = RecipeCandidate.outputOnly(
                "counted_capacity",
                List.of(
                        new RecipeCandidate.Output<>("a", 1),
                        new RecipeCandidate.Output<>("b", 1),
                        new RecipeCandidate.Output<>("c", 1)));
        for (int slotCount = 2; slotCount <= 3; slotCount++) {
            int[] calls = { 0 };
            ResourceSnapshot.SlotLimit<String> limits = (key, capacity) -> {
                calls[0]++;
                return capacity;
            };
            var slots = new ArrayList<ResourceSnapshot.OutputSlot<String>>();
            for (int slot = 0; slot < slotCount; slot++) {
                slots.add(new ResourceSnapshot.OutputSlot<>(null, 0, 1, limits));
            }
            var snapshot = new ResourceSnapshot<String>(5, Map.of(), slots);
            var session = RecipePlanner.prepareOutputs(snapshot, candidate);
            var zero = session.advance(0);
            assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, zero.status());
            assertEquals(0, zero.workUsed());
            assertEquals(0, calls[0], "Zero work must not probe key-specific capacity");
            RecipePlanner.SearchResult<String> result;
            int visits = 0;
            do {
                int before = calls[0];
                result = session.advance(1);
                assertEquals(1, result.workUsed());
                assertTrue(calls[0] - before <= 1, "One work performed multiple key-specific capacity probes");
                long work = session.totalWork();
                int after = calls[0];
                var paused = session.advance(0);
                assertEquals(result.status(), paused.status());
                assertEquals(0, paused.workUsed());
                assertEquals(work, session.totalWork());
                assertEquals(after, calls[0], "Zero-work continuation probed another capacity");
                assertTrue(++visits < 1000, "Capacity planning failed to finish under one-work slices");
            } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
            assertTrue(calls[0] > 0, "The test never exercised key-specific slot limits");
            if (slotCount == 3) {
                assertEquals(RecipePlanner.Status.SELECTED, result.status());
                assertEquals(
                        List.of(
                                new RecipePlan.Insertion<>(0, "a", 1),
                                new RecipePlan.Insertion<>(1, "b", 1),
                                new RecipePlan.Insertion<>(2, "c", 1)),
                        result.plan().orElseThrow().insertions());
            } else {
                assertEquals(RecipePlanner.Status.NO_MATCH, result.status());
                assertTrue(result.plan().isEmpty());
            }
            assertTrue(
                    snapshot.outputs().stream().allMatch(slot -> slot.key() == null && slot.count() == 0),
                    "Budgeted capacity checks changed the captured slot contents");
        }
    }

    @Test
    void selectedEmptySlotWitnessCollectionIsResumableAndChargedPerSlot() {
        int[] calls = { 0 };
        ResourceSnapshot.SlotLimit<String> limits = (key, capacity) -> {
            calls[0]++;
            return capacity;
        };
        var slots = new ArrayList<ResourceSnapshot.OutputSlot<String>>();
        for (int slot = 0; slot < 65; slot++) {
            slots.add(new ResourceSnapshot.OutputSlot<>(null, 0, 1, limits));
        }
        var snapshot = new ResourceSnapshot<String>(9, Map.of(), slots);
        var session = RecipePlanner.prepareOutputs(
                snapshot,
                RecipeCandidate.outputOnly("collected_witness", List.of(new RecipeCandidate.Output<>("a", 65))));
        long lastCapacityWork = -1;
        RecipePlanner.SearchResult<String> result;
        int visits = 0;
        do {
            int before = calls[0];
            long previousWork = session.totalWork();
            var paused = session.advance(0);
            assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, paused.status());
            assertEquals(0, paused.workUsed());
            assertEquals(before, calls[0]);
            assertEquals(previousWork, session.totalWork());
            result = session.advance(1);
            assertEquals(1, result.workUsed());
            assertTrue(calls[0] - before <= 1, "One work performed multiple capacity probes while collecting a large plan");
            if (calls[0] != before) {
                lastCapacityWork = session.totalWork();
            }
            assertTrue(++visits < 2000, "Large output witness did not finish under zero/one-work continuations");
        } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
        assertEquals(RecipePlanner.Status.SELECTED, result.status());
        assertTrue(lastCapacityWork >= 0);
        assertTrue(
                session.totalWork() - lastCapacityWork >= 65,
                "Collecting 65 chosen slots was hidden inside one work after the final capacity probe");
        var plan = result.plan().orElseThrow();
        assertEquals(9, plan.sourceRevision());
        assertEquals(65, plan.insertions().size());
        for (int slot = 0; slot < 65; slot++) {
            assertEquals(new RecipePlan.Insertion<>(slot, "a", 1), plan.insertions().get(slot));
        }
        assertTrue(plan.consumed().isEmpty());
        assertTrue(snapshot.outputs().stream().allMatch(slot -> slot.key() == null && slot.count() == 0));
    }

    @Test
    void overflowRowsCannotStealRequiredOutputSpace() {
        var snapshot = new ResourceSnapshot<String>(0, Map.of(), List.of(new ResourceSnapshot.OutputSlot<>(null, 0, 8)));
        var recipe = RecipeCandidate.outputOnly(
                "overflow",
                List.of(
                        new RecipeCandidate.Output<>("optional", 100, false, true),
                        new RecipeCandidate.Output<>("required", 6)));
        var session = RecipePlanner.prepareOutputs(snapshot, recipe);
        RecipePlanner.SearchResult<String> result;
        int continuations = 0;
        do {
            result = session.advance(1);
            assertTrue(result.workUsed() <= 1);
            assertTrue(++continuations < 100);
        } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
        var plan = result.plan().orElseThrow();
        assertEquals(List.of(new RecipePlan.Insertion<>(0, "required", 6)), plan.insertions());
    }

    @Test
    void overflowRowsFillMatchingRemainderOnceAndDiscardExcess() {
        var snapshot = new ResourceSnapshot<String>(0, Map.of(), List.of(new ResourceSnapshot.OutputSlot<>("same", 4, 10)));
        var recipe = RecipeCandidate.outputOnly(
                "overflow",
                List.of(
                        new RecipeCandidate.Output<>("same", 2),
                        new RecipeCandidate.Output<>("same", Long.MAX_VALUE, false, true),
                        new RecipeCandidate.Output<>("same", Long.MAX_VALUE, false, true)));
        var plan = RecipePlanner.prepareOutputs(snapshot, recipe).advance(100).plan().orElseThrow();
        assertEquals(List.of(new RecipePlan.Insertion<>(0, "same", 6)), plan.insertions());
    }

    @Test
    void overflowOnlyNeedsNoOutputSlotsButRequiredRowsStillBlock() {
        var snapshot = new ResourceSnapshot<String>(0, Map.of(), List.of());
        var optional = RecipeCandidate.outputOnly("optional", List.of(new RecipeCandidate.Output<>("a", 5, false, true)));
        assertTrue(
                RecipePlanner.prepareOutputs(snapshot, optional).advance(100).plan().orElseThrow().insertions().isEmpty());
        var required = RecipeCandidate.outputOnly("required", List.of(new RecipeCandidate.Output<>("a", 1)));
        assertEquals(RecipePlanner.Status.NO_MATCH, RecipePlanner.prepareOutputs(snapshot, required).advance(100).status());
    }

    private static RecipeCandidate<String> recipe(String id, int priority, String input, long amount, String output) {
        return new RecipeCandidate<String>(
                id,
                priority,
                List.of(new RecipeCandidate.Input<String>(input, amount)),
                List.of(new RecipeCandidate.Output<String>(output, 1)));
    }

    @Test
    void inputChanceZeroIsRequiredButNotSampledForDeduction() {
        var candidate = new RecipeCandidate<String>(
                "catalyst",
                0,
                List.of(
                        new RecipeCandidate.Input<>("minecraft:bucket", 1, 0),
                        new RecipeCandidate.Input<>("minecraft:diamond", 2, 1)),
                List.of(new RecipeCandidate.Output<>("minecraft:emerald", 1)));
        var sampled = RecipeStartPlan.sampledInputs(candidate, 42, 1);

        assertFalse(sampled.containsKey("minecraft:bucket"));
        assertEquals(2L, sampled.get("minecraft:diamond"));
    }

    @Test
    void inputChanceUsesOneDeterministicRollPerParallelInstance() {
        var candidate = new RecipeCandidate<String>(
                "probabilistic",
                0,
                List.of(new RecipeCandidate.Input<>("minecraft:diamond", 1, .5D)),
                List.of(new RecipeCandidate.Output<>("minecraft:emerald", 1)));
        assertEquals(RecipeStartPlan.sampledInputs(candidate, 81, 12), RecipeStartPlan.sampledInputs(candidate, 81, 12));
        assertTrue(RecipeStartPlan.sampledInputs(candidate, 81, 12).getOrDefault("minecraft:diamond", 0L) <= 12);
    }

    @Test
    void choosesHighestPriorityCompleteCandidate() {
        var snapshot = new ResourceSnapshot<String>(7, Map.of("minecraft:dirt", 2L), List.of(empty(0)));
        var selected = RecipePlanner.select(
                snapshot,
                List.of(recipe("low", 1, "minecraft:dirt", 1, "mmcece:b"), recipe("high", 5, "minecraft:dirt", 1, "mmcece:a")))
                .orElseThrow();
        assertEquals("high", selected.candidate().id());
        assertEquals(7, selected.sourceRevision());
    }

    @Test
    void aggregatesDuplicateInputsInsteadOfCheckingEachAgainstOriginalCount() {
        var candidate = new RecipeCandidate<String>(
                "duplicate",
                1,
                List.of(
                        new RecipeCandidate.Input<String>("minecraft:dirt", 2),
                        new RecipeCandidate.Input<String>("minecraft:dirt", 2)),
                List.of(new RecipeCandidate.Output<String>("mmcece:brick", 1)));
        var snapshot = new ResourceSnapshot<String>(0, Map.of("minecraft:dirt", 3L), List.of(empty(0)));
        assertTrue(RecipePlanner.select(snapshot, List.of(candidate)).isEmpty());
    }

    @Test
    void outputBlockedHighPriorityFallsThroughToLowerPriorityCandidate() {
        var snapshot = new ResourceSnapshot<String>(
                0,
                Map.of("minecraft:dirt", 1L),
                List.of(new ResourceSnapshot.OutputSlot<String>("mmcece:b", 63, 64)));
        var selected = RecipePlanner
                .select(
                        snapshot,
                        List.of(recipe("a", 10, "minecraft:dirt", 1, "mmcece:a"), recipe("b", 1, "minecraft:dirt", 1, "mmcece:b")))
                .orElseThrow();
        assertEquals("b", selected.candidate().id());
        assertEquals(1, selected.insertions().getFirst().count());
    }

    @Test
    void failedCandidateDoesNotLeaveCapacityReservationForNextCandidate() {
        var snapshot = new ResourceSnapshot<String>(
                0,
                Map.of("minecraft:dirt", 1L),
                List.of(new ResourceSnapshot.OutputSlot<String>(null, 0, 1)));
        var a = new RecipeCandidate<String>(
                "a",
                10,
                List.of(new RecipeCandidate.Input<String>("minecraft:dirt", 1)),
                List.of(new RecipeCandidate.Output<String>("mmcece:a", 2)));
        var b = recipe("b", 1, "minecraft:dirt", 1, "mmcece:b");
        assertEquals("b", RecipePlanner.select(snapshot, List.of(a, b)).orElseThrow().candidate().id());
    }

    @Test
    void plannerDoesNotMutateSnapshot() {
        var snapshot = new ResourceSnapshot<String>(3, Map.of("minecraft:dirt", 1L), List.of(empty(0)));
        RecipePlanner.select(snapshot, List.of(recipe("a", 1, "minecraft:dirt", 1, "mmcece:a"))).orElseThrow();
        assertEquals(1, snapshot.inputCount("minecraft:dirt"));
        assertEquals(0, snapshot.outputs().getFirst().count());
    }

    @Test
    void samePriorityOrderingIsStableByRecipeId() {
        var snapshot = new ResourceSnapshot<String>(0, Map.of("minecraft:dirt", 1L), List.of(empty(0)));
        var selected = RecipePlanner
                .select(
                        snapshot,
                        List.of(recipe("z", 2, "minecraft:dirt", 1, "mmcece:z"), recipe("a", 2, "minecraft:dirt", 1, "mmcece:a")))
                .orElseThrow();
        assertEquals("a", selected.candidate().id());
    }

    @Test
    void differentOutputsCannotShareOneEmptySlot() {
        var snapshot = new ResourceSnapshot<String>(0, Map.of("minecraft:dirt", 1L), List.of(empty(0)));
        var candidate = new RecipeCandidate<String>(
                "two_outputs",
                1,
                List.of(new RecipeCandidate.Input<String>("minecraft:dirt", 1)),
                List.of(new RecipeCandidate.Output<String>("mmcece:a", 1), new RecipeCandidate.Output<String>("mmcece:b", 1)));
        assertTrue(RecipePlanner.select(snapshot, List.of(candidate)).isEmpty());
    }

    @Test
    void existingMatchingStackIsPreferredOverWildcardSlot() {
        var snapshot = new ResourceSnapshot<String>(
                0,
                Map.of("minecraft:dirt", 1L),
                List.of(
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 1),
                        new ResourceSnapshot.OutputSlot<String>("mmcece:b", 63, 64)));
        var candidate = new RecipeCandidate<String>(
                "two_outputs",
                1,
                List.of(new RecipeCandidate.Input<String>("minecraft:dirt", 1)),
                List.of(new RecipeCandidate.Output<String>("mmcece:b", 1), new RecipeCandidate.Output<String>("mmcece:a", 1)));
        var plan = RecipePlanner.select(snapshot, List.of(candidate)).orElseThrow();
        assertEquals(List.of(1, 0), plan.insertions().stream().map(RecipePlan.Insertion::slot).toList());
    }

    @Test
    void overflowingDuplicateRequirementIsRejected() {
        var candidate = new RecipeCandidate<String>(
                "overflow",
                1,
                List.of(
                        new RecipeCandidate.Input<String>("minecraft:dirt", Long.MAX_VALUE),
                        new RecipeCandidate.Input<String>("minecraft:dirt", 1)),
                List.of(new RecipeCandidate.Output<String>("mmcece:a", 1)));
        var snapshot = new ResourceSnapshot<String>(0, Map.of("minecraft:dirt", Long.MAX_VALUE), List.of(empty(0)));
        assertThrows(IllegalArgumentException.class, () -> RecipePlanner.select(snapshot, List.of(candidate)));
    }

    @Test
    void unequalEmptyCapacitiesRequireExactAssignment() {
        var snapshot = new ResourceSnapshot<String>(
                0,
                Map.of("minecraft:dirt", 1L),
                List.of(
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 1),
                        new ResourceSnapshot.OutputSlot<String>(null, 0, 64)));
        var candidate = new RecipeCandidate<String>(
                "mixed",
                1,
                List.of(new RecipeCandidate.Input<String>("minecraft:dirt", 1)),
                List.of(new RecipeCandidate.Output<String>("a", 64), new RecipeCandidate.Output<String>("b", 1)));
        var plan = RecipePlanner.select(snapshot, List.of(candidate)).orElseThrow();
        assertEquals(65, plan.insertions().stream().mapToLong(RecipePlan.Insertion::count).sum());
        assertEquals("b", plan.insertions().stream().filter(i -> i.slot() == 0).findFirst().orElseThrow().key());
    }

    @Test
    void budgetExhaustionDoesNotSelectALowerPriorityRecipeOrClaimNoMatch() {
        var snapshot = new ResourceSnapshot<String>(0, Map.of("minecraft:dirt", 1L), List.of(empty(0)));
        var result = RecipePlanner.search(
                snapshot,
                List.of(recipe("a", 10, "minecraft:dirt", 1, "a"), recipe("b", 0, "minecraft:dirt", 1, "b")),
                2);
        assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, result.status());
        assertEquals(2, result.workUsed());
        assertTrue(result.plan().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> RecipePlanner.search(snapshot, List.of(), -1));
    }

    @Test
    void rareRequiredInputSkipsAnImpossibleHighPriorityCandidateWithoutChangingFallback() {
        var high = new RecipeCandidate<String>(
                "high",
                10,
                List.of(
                        new RecipeCandidate.Input<String>("rare_a", 1),
                        new RecipeCandidate.Input<String>("rare_b", 1),
                        new RecipeCandidate.Input<String>("rare_c", 1),
                        new RecipeCandidate.Input<String>("rare_d", 1)),
                List.of(new RecipeCandidate.Output<String>("high_output", 1)));
        var low = recipe("low", 1, "present", 1, "low_output");
        var snapshot = new ResourceSnapshot<String>(0, Map.of("present", 1L), List.of(empty(0)));
        var compiled = new CompiledRecipeSet<>(List.of(high, low));
        assertEquals(1, compiled.entriesFor(snapshot, false).size());
        var session = RecipePlanner.prepare(snapshot, compiled);

        RecipePlanner.SearchResult<String> result;
        do {
            result = session.advance(1);
            assertTrue(result.workUsed() <= 1);
        } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);

        assertEquals(RecipePlanner.Status.SELECTED, result.status());
        assertEquals("low", result.plan().orElseThrow().candidate().id());
        assertTrue(session.totalWork() > 0, "The filtered session should still perform the selected candidate work");
    }

    @Test
    void fullOutputAndOutputOnlyChangesReevaluatePriority() {
        var a = recipe("a", 10, "minecraft:dirt", 1, "a");
        var b = recipe("b", 1, "minecraft:dirt", 1, "b");
        assertTrue(
                RecipePlanner.select(
                        new ResourceSnapshot<String>(
                                0,
                                Map.of("minecraft:dirt", 1L),
                                List.of(new ResourceSnapshot.OutputSlot<String>("b", 64, 64))),
                        List.of(a, b)).isEmpty());
        assertEquals(
                "a",
                RecipePlanner
                        .select(new ResourceSnapshot<String>(1, Map.of("minecraft:dirt", 1L), List.of(empty(0))), List.of(a, b))
                        .orElseThrow().candidate().id());
    }

    @Test
    void exactAllocationMatchesIndependentSlotTypeEnumeration() {
        var random = new Random(0x2406L);
        for (int example = 0; example < 1000; example++) {
            var slots = new ArrayList<ResourceSnapshot.OutputSlot<String>>();
            for (int i = 0, n = random.nextInt(5); i < n; i++) {
                int type = random.nextInt(4), capacity = 1 + random.nextInt(5);
                slots.add(
                        new ResourceSnapshot.OutputSlot<String>(
                                type == 3 ? null : "o" + type,
                                type == 3 ? 0 : random.nextInt(capacity + 1),
                                capacity));
            }
            var outputs = new ArrayList<RecipeCandidate.Output<String>>();
            long[] wanted = new long[3];
            for (int type = 0; type < 3; type++) {
                wanted[type] = 1 + random.nextInt(6);
                outputs.add(new RecipeCandidate.Output<String>("o" + type, wanted[type]));
            }
            var candidate = new RecipeCandidate<String>(
                    "test",
                    0,
                    List.of(new RecipeCandidate.Input<String>("dirt", 1)),
                    outputs);
            boolean reference = enumerate(slots, 0, wanted, new long[3]);
            var result = RecipePlanner
                    .search(new ResourceSnapshot<String>(0, Map.of("dirt", 1L), slots), List.of(candidate), 100_000);
            assertNotEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, result.status());
            assertEquals(reference, result.plan().isPresent(), "Example " + example + ": " + slots);
            result.plan().ifPresent(plan -> {
                long[] totals = new long[3], slotTotals = new long[slots.size()];
                String[] types = new String[slots.size()];
                for (var insertion : plan.insertions()) {
                    int slot = insertion.slot();
                    if (types[slot] != null) {
                        assertEquals(types[slot], insertion.key());
                    }
                    if (slots.get(slot).key() != null) {
                        assertEquals(slots.get(slot).key(), insertion.key());
                    }
                    types[slot] = insertion.key();
                    totals[Integer.parseInt(insertion.key().substring(1))] += insertion.count();
                    slotTotals[slot] += insertion.count();
                    assertTrue(slotTotals[slot] <= slots.get(slot).capacity() - slots.get(slot).count());
                }
                assertArrayEquals(wanted, totals);
            });
        }
    }

    // Independent oracle assigns a whole empty slot to a type and compares summed
    // capacity.
    private static boolean enumerate(List<ResourceSnapshot.OutputSlot<String>> slots, int index, long[] wanted, long[] capacity) {
        if (index == slots.size()) {
            for (int i = 0; i < wanted.length; i++) {
                if (capacity[i] < wanted[i]) {
                    return false;
                }
            }
            return true;
        }
        var slot = slots.get(index);
        for (int type = 0; type < 3; type++) {
            if (slot.key() != null && !slot.key().equals("o" + type)) {
                continue;
            }
            capacity[type] += slot.capacity() - slot.count();
            if (enumerate(slots, index + 1, wanted, capacity)) {
                return true;
            }
            capacity[type] -= slot.capacity() - slot.count();
        }
        return false;
    }

    private static ResourceSnapshot.OutputSlot<String> empty(long count) {
        return new ResourceSnapshot.OutputSlot<String>(null, count, 64);
    }
}
