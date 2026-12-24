package com.lw.modularmachine.machine.recipe.execution;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TickInputAllocationRebindingTest {

    private static final long STRUCTURE = 31;
    private static final long EPOCH = 12;

    @Test
    void startupRebindingAcceptsQuantityChangesWithoutChangingTheSampledWitness() {
        var address = new Object();
        var sources = List.of(List.of(supply(address, "tank", "feed", "water", 10)));
        var demands = List.of(demand(0, "feed", "water", 7, 3));
        try (var plan = complete(sources, demands)) {
            var debits = plan.debits();
            for (long amount : new long[] { 7, 9, 10, 20 }) {
                var fresh = List.of(List.of(supply(address, "tank", "feed", "water", amount, 2)));
                assertTrue(plan.canBind(STRUCTURE, EPOCH, List.of(), fresh, demands));
                assertFalse(plan.matches(STRUCTURE, EPOCH, List.of(), fresh, demands));
                assertEquals(debits, plan.debits());
            }
            assertEquals(List.of(new TickInputAllocation.Debit(0, 0, 3)), debits);
        }
    }

    @Test
    void zeroSampleRetainsTheFullOriginalRequirementAtItsSelectedAddress() {
        var selected = new Object();
        var alternate = new Object();
        var sources = List.of(
                List.of(
                        supply(selected, "selected", "feed", "hydrogen", 8),
                        supply(alternate, "alternate", "feed", "hydrogen", 8)));
        var demands = List.of(demand(0, "feed", "hydrogen", 5, 0));
        try (var plan = complete(sources, demands)) {
            assertTrue(plan.debits().isEmpty());
            assertTrue(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(
                                    List.of(
                                            supply(selected, "selected", "feed", "hydrogen", 5, 2),
                                            supply(alternate, "alternate", "feed", null, 0, 2))),
                            demands));
            assertFalse(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(
                                    List.of(
                                            supply(selected, "selected", "feed", "hydrogen", 4, 2),
                                            supply(alternate, "alternate", "feed", "hydrogen", 100, 2))),
                            demands));
            assertFalse(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(
                                    List.of(
                                            supply(selected, "selected", "feed", "oxygen", 100, 2),
                                            supply(alternate, "alternate", "feed", "hydrogen", 100, 2))),
                            demands));
        }
    }

    @Test
    void fullProofAndSampledPaymentUseSeparateCapacityPasses() {
        var address = new Object();
        var sources = List.of(List.of(supply(address, "tank", "feed", "water", 10)));
        var demands = List.of(demand(0, "feed", "water", 8, 5));
        try (var plan = complete(sources, demands)) {
            assertTrue(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(List.of(supply(address, "tank", "feed", "water", 8, 2))),
                            demands));
            assertFalse(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(List.of(supply(address, "tank", "feed", "water", 7, 2))),
                            demands));
            assertEquals(5, plan.debits().stream().mapToLong(TickInputAllocation.Debit::amount).sum());
        }
    }

    @Test
    void sharedSourceViewsMustFundTheirJointFullDemandExactlyOnce() {
        var address = new Object();
        var original = supply(address, "shared", "feed", "water", 10);
        var sources = List.of(List.of(original), List.of(original));
        var demands = List.of(demand(0, "feed", "water", 3, 2), demand(1, "feed", "water", 4, 2));
        try (var plan = complete(sources, demands)) {
            var enough = supply(address, "shared", "feed", "water", 7, 2);
            assertTrue(plan.canBind(STRUCTURE, EPOCH, List.of(), List.of(List.of(enough), List.of(enough)), demands));
            var shortSupply = supply(address, "shared", "feed", "water", 6, 2);
            assertFalse(
                    plan.canBind(STRUCTURE, EPOCH, List.of(), List.of(List.of(shortSupply), List.of(shortSupply)), demands));
            assertFalse(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(List.of(enough), List.of(supply(address, "shared", "feed", "water", 8, 2))),
                            demands));
            assertFalse(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(List.of(enough), List.of(supply(address, "shared", "feed", "water", 7, 3))),
                            demands));
            assertEquals(4, plan.debits().stream().mapToLong(TickInputAllocation.Debit::amount).sum());
        }
    }

    @Test
    void unselectedTanksMayChangeKeysAndCrossEmptyWithoutReplacingSelectedMaterial() {
        var address = new Object();
        var extra = new Object();
        var sources = List
                .of(List.of(supply(address, "selected", "feed", "water", 9), supply(extra, "unused", "feed", null, 0)));
        var demands = List.of(demand(0, "feed", "water", 6, 4));
        try (var plan = complete(sources, demands)) {
            assertTrue(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(
                                    List.of(
                                            supply(address, "selected", "feed", "water", 6, 2),
                                            supply(extra, "unused", "feed", "lava", 100, 2))),
                            demands));
            assertTrue(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(
                                    List.of(
                                            supply(address, "selected", "feed", "water", 20, 3),
                                            supply(extra, "unused", "feed", null, 0, 3))),
                            demands));
        }
    }

    @Test
    void startupRebindingCannotMoveDemandAcrossPhysicalSourcesOrSelectors() {
        var selected = new Object();
        var otherSelector = new Object();
        var sources = List.of(
                List.of(
                        supply(selected, "selected", "feed", "water", 8),
                        supply(otherSelector, "coolant", "coolant", "water", 100)));
        var demands = List.of(demand(0, "feed", "water", 5, 3));
        try (var plan = complete(sources, demands)) {
            assertFalse(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(
                                    List.of(
                                            supply(selected, "selected", "feed", "water", 4, 2),
                                            supply(otherSelector, "coolant", "coolant", "water", 100, 2))),
                            demands));
            assertFalse(
                    plan.canBind(
                            STRUCTURE,
                            EPOCH,
                            List.of(),
                            List.of(
                                    List.of(
                                            supply(selected, "selected", "coolant", "water", 8, 2),
                                            supply(otherSelector, "coolant", "feed", "water", 100, 2))),
                            demands));
        }
    }

    @Test
    void completedWitnessKeepsViewOrderIdentityGroupsAndFrozenDemands() {
        var address = new Object();
        var original = supply(address, "tank", "feed", "water", 8);
        var sources = List.of(List.of(original));
        var demands = List.of(demand(0, "feed", "water", 5, 3));
        try (var plan = complete(sources, demands)) {
            assertFalse(plan.canBind(STRUCTURE + 1, EPOCH, List.of(), sources, demands));
            assertFalse(plan.canBind(STRUCTURE, EPOCH + 1, List.of(), sources, demands));
            assertFalse(plan.canBind(STRUCTURE, EPOCH, List.of(), sources, List.of(demand(0, "feed", "water", 5, 2))));
            assertFalse(plan.canBind(STRUCTURE, EPOCH, List.of(), List.of(), demands));
            assertFalse(plan.canBind(STRUCTURE, EPOCH, List.of(), List.of(List.of()), demands));
            for (var replacement : List.of(
                    supply(new Object(), "tank", "feed", "water", 8),
                    supply(address, "other_part", "feed", "water", 8),
                    new TickInputAllocation.Supply<>(address, "tank", 2, 1, "feed", "water", 8))) {
                assertFalse(plan.canBind(STRUCTURE, EPOCH, List.of(), List.of(List.of(replacement)), demands));
            }
        }
    }

    @Test
    void incompleteAndClosedAllocationsCannotBindFreshAuthority() {
        var sources = List.of(List.of(supply(new Object(), "tank", "feed", "water", 8)));
        var demands = List.of(demand(0, "feed", "water", 5, 3));
        var plan = new TickInputAllocation<>(STRUCTURE, EPOCH, List.of(), sources, demands);
        assertFalse(plan.canBind(STRUCTURE, EPOCH, List.of(), sources, demands));
        finish(plan);
        assertTrue(plan.canBind(STRUCTURE, EPOCH, List.of(), sources, demands));
        plan.close();
        assertFalse(plan.canBind(STRUCTURE, EPOCH, List.of(), sources, demands));
    }

    private static TickInputAllocation<String> complete(List<List<TickInputAllocation.Supply<String>>> sources, List<TickInputAllocation.Demand<String>> demands) {
        var plan = new TickInputAllocation<>(STRUCTURE, EPOCH, List.of(), sources, demands);
        finish(plan);
        assertEquals(TickInputAllocation.Status.READY, plan.status());
        return plan;
    }

    private static void finish(TickInputAllocation<?> plan) {
        int visits = 0;
        while (plan.pending()) {
            assertEquals(1, plan.advance(1));
            assertTrue(++visits < 1000);
        }
    }

    private static TickInputAllocation.Supply<String> supply(Object address, String part, String selector, String resource, long amount) {
        return supply(address, part, selector, resource, amount, 1);
    }

    private static TickInputAllocation.Supply<String> supply(Object address, String part, String selector, String resource, long amount, long revision) {
        return new TickInputAllocation.Supply<>(address, part, revision, 0, selector, resource, amount);
    }

    private static TickInputAllocation.Demand<String> demand(int source, String selector, String resource, long fullAmount, long sampledAmount) {
        return new TickInputAllocation.Demand<>(source, selector, resource, fullAmount, sampledAmount);
    }
}
