package com.lw.modularmachine.machine.recipe.execution;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickInputAllocationTest {

    private static final long STRUCTURE = 17;
    private static final long EPOCH = 9;

    @Test
    void zeroBudgetDoesNoWorkAndSingleWorkSlicesNeverExposePartialDebits() {
        var sources = List.of(List.of(
                supply(new Object(), "wrong_selector", "other", "water", 10),
                supply(new Object(), "wrong_resource", "feed", "lava", 10),
                supply(new Object(), "first", "feed", "water", 2),
                supply(new Object(), "second", "feed", "water", 3)));
        var demands = List.of(demand(0, "feed", "water", 5, 3));
        try (var plan = allocation(sources, demands)) {
            assertEquals(0, plan.advance(0));
            assertEquals(TickInputAllocation.Status.PENDING, plan.status());
            assertThrows(IllegalStateException.class, plan::debits);
            int visits = 0;
            while (plan.pending()) {
                assertThrows(IllegalStateException.class, plan::debits);
                assertEquals(1, plan.advance(1));
                assertEquals(0, plan.advance(0));
                assertTrue(++visits < 100, "A bounded input view did not finish in one-work slices");
            }
            assertEquals(TickInputAllocation.Status.READY, plan.status());
            assertEquals(0, plan.advance(1));
            assertWitness(plan.debits(), sources, demands);
            assertEquals(3, plan.debits().stream().mapToLong(TickInputAllocation.Debit::amount).sum());
        }
    }

    @Test
    void zeroSampleStillRequiresTheFullAvailabilityProof() {
        var demands = List.of(demand(0, "feed", "hydrogen", 5, 0));
        try (var shortPlan = allocation(
                List.of(List.of(supply(new Object(), "tank", "feed", "hydrogen", 4))), demands)) {
            finish(shortPlan, 1);
            assertEquals(TickInputAllocation.Status.INSUFFICIENT, shortPlan.status());
            assertThrows(IllegalStateException.class, shortPlan::debits);
        }
        try (var fundedPlan = allocation(
                List.of(List.of(supply(new Object(), "tank", "feed", "hydrogen", 5))), demands)) {
            finish(fundedPlan, 1);
            assertEquals(TickInputAllocation.Status.READY, fundedPlan.status());
            assertTrue(fundedPlan.debits().isEmpty());
        }
    }

    @Test
    void differentSourceViewsReserveOnePhysicalCapacity() {
        var shared = new Object();
        var privateTank = new Object();
        var sharedSupply = supply(shared, "shared", "feed", "water", 5);
        var demands = List.of(demand(0, "feed", "water", 3, 2), demand(1, "feed", "water", 4, 3));
        var shortSources = List.of(List.of(sharedSupply), List.of(sharedSupply));
        try (var shortPlan = allocation(shortSources, demands)) {
            finish(shortPlan, 2);
            assertEquals(TickInputAllocation.Status.INSUFFICIENT, shortPlan.status());
            assertThrows(IllegalStateException.class, shortPlan::debits);
        }
        var sources = List.of(List.of(sharedSupply), List.of(
                sharedSupply, supply(privateTank, "private", "feed", "water", 2)));
        try (var plan = allocation(sources, demands)) {
            finish(plan, 1);
            assertEquals(TickInputAllocation.Status.READY, plan.status());
            assertWitness(plan.debits(), sources, demands);
            assertEquals(5, plan.debits().stream().mapToLong(TickInputAllocation.Debit::amount).sum());
        }
    }

    @Test
    void selectorAndResourceMustBothMatchEvenWhenOtherTanksHaveEnoughStock() {
        var demands = List.of(demand(0, "feed", "hydrogen", 3, 2));
        var wrong = List.of(
                supply(new Object(), "wrong_selector", "coolant", "hydrogen", 100),
                supply(new Object(), "wrong_resource", "feed", "oxygen", 100));
        try (var plan = allocation(List.of(wrong), demands)) {
            finish(plan, 1);
            assertEquals(TickInputAllocation.Status.INSUFFICIENT, plan.status());
        }
        var sources = List.of(List.of(
                wrong.getFirst(), wrong.getLast(), supply(new Object(), "correct", "feed", "hydrogen", 3)));
        try (var plan = allocation(sources, demands)) {
            finish(plan, 1);
            assertEquals(TickInputAllocation.Status.READY, plan.status());
            assertWitness(plan.debits(), sources, demands);
            assertTrue(plan.debits().stream().allMatch(debit -> debit.hatch() == 2));
        }
    }

    @Test
    void retainedPlanMatchesOnlyItsOriginalFreshSnapshotAndExecutionContext() {
        var address = new Object();
        var original = supply(address, "tank", "feed", "water", 8);
        var sources = List.of(List.of(original));
        var demands = List.of(demand(0, "feed", "water", 6, 4));
        try (var plan = allocation(sources, demands)) {
            plan.advance(1);
            assertTrue(plan.matches(STRUCTURE, EPOCH, List.of(), sources, demands));
            assertFalse(plan.matches(STRUCTURE + 1, EPOCH, List.of(), sources, demands));
            assertFalse(plan.matches(STRUCTURE, EPOCH + 1, List.of(), sources, demands));
            for (var changed : List.of(
                    supply(new Object(), "tank", "feed", "water", 8),
                    supply(address, "replacement_part", "feed", "water", 8),
                    new TickInputAllocation.Supply<>(address, "tank", original.revision() + 1, 0, "feed", "water", 8),
                    new TickInputAllocation.Supply<>(address, "tank", original.revision(), 1, "feed", "water", 8),
                    supply(address, "tank", "coolant", "water", 8),
                    supply(address, "tank", "feed", "lava", 8),
                    supply(address, "tank", "feed", "water", 7))) {
                assertFalse(plan.matches(STRUCTURE, EPOCH, List.of(), List.of(List.of(changed)), demands));
            }
            assertFalse(plan.matches(
                    STRUCTURE, EPOCH, List.of(), sources, List.of(demand(0, "feed", "water", 6, 3))));
            plan.close();
            assertFalse(plan.matches(STRUCTURE, EPOCH, List.of(), sources, demands));
            assertThrows(IllegalStateException.class, plan::debits);
        }
    }

    @Test
    void inconsistentAliasesAreStaleAndDoNotPublishAWitness() {
        var address = new Object();
        var first = supply(address, "first_view", "feed", "water", 8);
        var demands = List.of(demand(0, "feed", "water", 3, 2), demand(1, "feed", "water", 3, 1));
        for (var changed : List.of(
                supply(address, "second_view", "feed", "water", 9),
                new TickInputAllocation.Supply<>(address, "second_view", first.revision() + 1, 0, "feed", "water", 8))) {
            try (var plan = allocation(List.of(List.of(first), List.of(changed)), demands)) {
                finish(plan, 1);
                assertEquals(TickInputAllocation.Status.STALE, plan.status());
                assertThrows(IllegalStateException.class, plan::debits);
            }
        }
    }

    @Test
    void largeAndSmallSlicesChooseTheSameValidLongQuantityWitness() {
        var shared = supply(new Object(), "shared", "feed", "water", 6_000_000_000L);
        var extra = supply(new Object(), "extra", "feed", "water", 3_000_000_000L);
        var coolant = supply(new Object(), "coolant", "coolant", "water", 4);
        var sources = List.of(List.of(shared, extra, coolant), List.of(shared, extra));
        var demands = List.of(
                demand(0, "feed", "water", 5_000_000_000L, 3_000_000_000L),
                demand(1, "feed", "water", 4_000_000_000L, 2_000_000_000L),
                demand(0, "coolant", "water", 4, 1));
        try (var singleWork = allocation(sources, demands); var largeSlice = allocation(sources, demands)) {
            int smallWork = finish(singleWork, 1);
            int largeWork = finish(largeSlice, 4096);
            assertEquals(TickInputAllocation.Status.READY, singleWork.status());
            assertEquals(TickInputAllocation.Status.READY, largeSlice.status());
            assertEquals(smallWork, largeWork);
            assertEquals(singleWork.debits(), largeSlice.debits());
            assertWitness(singleWork.debits(), sources, demands);
            assertEquals(5_000_000_001L, singleWork.debits().stream().mapToLong(TickInputAllocation.Debit::amount).sum());
        }
    }

    private static TickInputAllocation<String> allocation(List<List<TickInputAllocation.Supply<String>>> sources, List<TickInputAllocation.Demand<String>> demands) {
        return new TickInputAllocation<>(STRUCTURE, EPOCH, List.of(), sources, demands);
    }

    private static TickInputAllocation.Supply<String> supply(Object address, String part, String selector, String resource, long amount) {
        return new TickInputAllocation.Supply<>(address, part, 1, 0, selector, resource, amount);
    }

    private static TickInputAllocation.Demand<String> demand(int source, String selector, String resource, long full, long sampled) {
        return new TickInputAllocation.Demand<>(source, selector, resource, full, sampled);
    }

    private static int finish(TickInputAllocation<?> plan, int slice) {
        int total = 0;
        int visits = 0;
        while (plan.pending()) {
            int used = plan.advance(slice);
            assertTrue(used > 0 && used <= slice, "A pending input plan escaped its work allowance");
            total += used;
            assertTrue(++visits < 1000, "Detached input reservation did not terminate");
        }
        return total;
    }

    private record DemandKey(int source, String selector, String resource) {}

    private static void assertWitness(List<TickInputAllocation.Debit> debits, List<List<TickInputAllocation.Supply<String>>> sources, List<TickInputAllocation.Demand<String>> demands) {
        var physicalTotals = new HashMap<Object, Long>();
        var actual = new HashMap<DemandKey, Long>();
        for (var debit : debits) {
            assertTrue(debit.source() >= 0 && debit.source() < sources.size());
            var source = sources.get(debit.source());
            assertTrue(debit.hatch() >= 0 && debit.hatch() < source.size());
            var supply = source.get(debit.hatch());
            assertTrue(debit.amount() > 0);
            long reserved = physicalTotals.merge(supply.address(), debit.amount(), Math::addExact);
            assertTrue(reserved <= supply.amount(), "Aliased views exceeded their common physical capacity");
            actual.merge(new DemandKey(debit.source(), supply.selector(), supply.resource()), debit.amount(), Math::addExact);
        }
        Map<DemandKey, Long> expected = new HashMap<>();
        for (var demand : demands) {
            if (demand.sampledAmount() > 0) {
                expected.merge(
                        new DemandKey(demand.source(), demand.selector(), demand.resource()),
                        demand.sampledAmount(),
                        Math::addExact);
            }
        }
        assertEquals(expected, actual);
    }
}
