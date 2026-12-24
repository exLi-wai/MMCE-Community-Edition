package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ToolCapacityAllocationTest {

    @Test
    void supplyStateInitializationConsumesBudgetAndEmptyDemandRemainsImmediate() {
        var supplies = new ToolCapacityAllocation.Supply[128];
        Arrays.fill(supplies, new ToolCapacityAllocation.Supply(2, 10, 8));
        var checks = new AtomicInteger();
        var allocation = new ToolCapacityAllocation(
                supplies,
                new ToolCapacityAllocation.Demand[] { new ToolCapacityAllocation.Demand(1, 3) },
                (row, supply) -> {
                    checks.incrementAndGet();
                    return true;
                });

        assertEquals(0, allocation.advance(0));
        assertFalse(allocation.complete());
        assertEquals(supplies.length, allocation.advance(supplies.length));
        assertEquals(0, checks.get(), "Supply initialization must finish before matching starts");
        assertFalse(allocation.complete());
        finish(allocation, 512);
        assertTrue(allocation.feasible());
        assertEquals(List.of(new ToolCapacityAllocation.Operation(0, 0, 1, 3)), allocation.operations());
        assertEquals(1, allocation.reservedItems(0));
        assertEquals(1, allocation.remainingOrdinaryCapacity(0));

        var empty = new ToolCapacityAllocation(supplies, new ToolCapacityAllocation.Demand[0], (row, supply) -> {
            fail("An empty tool demand cannot invoke the matcher");
            return false;
        });
        assertTrue(empty.complete());
        assertTrue(empty.feasible());
        assertEquals(0, empty.advance(0));
        for (int supply = 0; supply < supplies.length; supply++) {
            assertEquals(0, empty.reservedItems(supply));
            assertEquals(supplies[supply].count(), empty.remainingOrdinaryCapacity(supply));
        }
        empty.rejectSolution();
        assertEquals(1, empty.advance(1));
        assertFalse(empty.feasible());
    }

    @Test
    void toolWitnessCanBeRejectedWhenItConsumesAnOrdinaryOnlySupply() {
        var supplies = new ToolCapacityAllocation.Supply[] {
                new ToolCapacityAllocation.Supply(1, 100, 0),
                new ToolCapacityAllocation.Supply(1, 100, 1)
        };
        var allocation = new ToolCapacityAllocation(
                supplies,
                new ToolCapacityAllocation.Demand[] { new ToolCapacityAllocation.Demand(1, 1) },
                (row, supply) -> true);

        while (!allocation.complete()) {
            assertTrue(allocation.advance(1) <= 1);
        }
        assertTrue(allocation.feasible());
        assertEquals(0, allocation.remainingOrdinaryCapacity(0));
        allocation.rejectSolution();

        while (!allocation.complete()) {
            assertTrue(allocation.advance(1) <= 1);
        }
        assertTrue(allocation.feasible());
        assertEquals(1, allocation.remainingOrdinaryCapacity(0));
        assertEquals(0, allocation.remainingOrdinaryCapacity(1));
        assertEquals(1, allocation.operations().getFirst().supply());
    }

    @Test
    void incompleteBudgetedSearchDoesNotExposeAFalseNegative() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] { new ToolCapacityAllocation.Supply(1, 100, 0) },
                new ToolCapacityAllocation.Demand[] { new ToolCapacityAllocation.Demand(100, 1) },
                (row, supply) -> true);

        assertEquals(0, allocation.advance(0));
        assertFalse(allocation.complete());
        assertThrows(IllegalStateException.class, allocation::feasible);
        assertEquals(1, allocation.advance(1));

        assertFalse(allocation.complete());
        assertThrows(IllegalStateException.class, allocation::feasible);
    }

    @Test
    void proofLimitStopsAsInconclusiveInsteadOfClaimingInfeasible() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] {
                        new ToolCapacityAllocation.Supply(1, 1, 0),
                        new ToolCapacityAllocation.Supply(1, 1, 0),
                        new ToolCapacityAllocation.Supply(1, 1, 0),
                        new ToolCapacityAllocation.Supply(1, 1, 0)
                },
                new ToolCapacityAllocation.Demand[] {
                        new ToolCapacityAllocation.Demand(1, 1),
                        new ToolCapacityAllocation.Demand(1, 1),
                        new ToolCapacityAllocation.Demand(1, 1),
                        new ToolCapacityAllocation.Demand(1, 1)
                },
                (row, supply) -> supply < 3,
                12);

        while (!allocation.complete()) {
            allocation.advance(1);
        }

        assertTrue(allocation.inconclusive());
        assertThrows(IllegalStateException.class, allocation::feasible);
    }

    @Test
    void nonmatchingSupplyChecksConsumeOneWorkUnitEach() {
        var supplies = new ToolCapacityAllocation.Supply[512];
        for (int index = 0; index < supplies.length; index++) {
            supplies[index] = new ToolCapacityAllocation.Supply(1, 100, 0);
        }
        var checks = new AtomicInteger();
        var allocation = new ToolCapacityAllocation(
                supplies,
                new ToolCapacityAllocation.Demand[] { new ToolCapacityAllocation.Demand(1, 1) },
                (row, supply) -> {
                    checks.incrementAndGet();
                    return false;
                });

        assertEquals(0, allocation.advance(0));
        assertEquals(0, checks.get());
        int totalWork = 0;
        while (!allocation.complete() && totalWork < 2048) {
            int before = checks.get();
            int used = allocation.advance(1);
            assertTrue(used >= 0 && used <= 1);
            assertTrue(checks.get() - before <= used, "Matching checks escaped the owner work budget");
            totalWork += used;
        }
        assertTrue(allocation.complete());
        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
        assertEquals(512, checks.get());
        assertTrue(totalWork >= checks.get());
    }

    @Test
    void operationsPreserveOrderedDamageAcrossRows() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] { new ToolCapacityAllocation.Supply(2, 10, 8) },
                new ToolCapacityAllocation.Demand[] {
                        new ToolCapacityAllocation.Demand(1, 3),
                        new ToolCapacityAllocation.Demand(1, 1)
                },
                (row, supply) -> true);

        while (!allocation.complete()) {
            allocation.advance(2);
        }

        assertTrue(allocation.feasible());
        assertEquals(2, allocation.operations().size());
        assertEquals(0, allocation.remainingOrdinaryCapacity(0));
    }

    @Test
    void sharedTotalCapacityProvesElevenOneUseRowsCannotUseTenTools() {
        var supplies = new ToolCapacityAllocation.Supply[10];
        var demands = new ToolCapacityAllocation.Demand[11];
        for (int index = 0; index < supplies.length; index++) {
            supplies[index] = new ToolCapacityAllocation.Supply(1, 59, 0);
        }
        for (int index = 0; index < demands.length; index++) {
            demands[index] = new ToolCapacityAllocation.Demand(1, 1000);
        }
        var allocation = new ToolCapacityAllocation(supplies, demands, (row, supply) -> true);

        finish(allocation, 64);

        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
    }

    @Test
    void singleRowBoundOnlyCountsMatchingSupplies() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] {
                        new ToolCapacityAllocation.Supply(1, 100, 0),
                        new ToolCapacityAllocation.Supply(1, 100, 0)
                },
                new ToolCapacityAllocation.Demand[] { new ToolCapacityAllocation.Demand(101, 1) },
                (row, supply) -> supply == 0);

        finish(allocation, 32);

        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
    }

    @Test
    void differentDurabilitiesUseAnOptimisticSharedCapacityBound() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] { new ToolCapacityAllocation.Supply(1, 10, 0) },
                new ToolCapacityAllocation.Demand[] {
                        new ToolCapacityAllocation.Demand(1, 8),
                        new ToolCapacityAllocation.Demand(2, 1)
                },
                (row, supply) -> true);

        finish(allocation, 64);

        assertTrue(allocation.feasible());
        assertEquals(0, allocation.remainingOrdinaryCapacity(0));
    }

    @Test
    void hugeCapacitiesSaturateWithoutPerOperationIterationOrOverflow() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] {
                        new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
                        new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
                        new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0)
                },
                new ToolCapacityAllocation.Demand[] { new ToolCapacityAllocation.Demand(Long.MAX_VALUE, 1) },
                (row, supply) -> true);

        finish(allocation, 64);

        assertTrue(allocation.feasible());
        assertEquals(Long.MAX_VALUE, allocation.operations().stream()
                .mapToLong(ToolCapacityAllocation.Operation::amount).reduce(0, Math::addExact));
    }

    @Test
    void overflowingTotalDemandStillProvesInsufficientSmallCapacity() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] { new ToolCapacityAllocation.Supply(1, 100, 0) },
                new ToolCapacityAllocation.Demand[] {
                        new ToolCapacityAllocation.Demand(Long.MAX_VALUE, 1),
                        new ToolCapacityAllocation.Demand(1, 1)
                },
                (row, supply) -> true);

        finish(allocation, 32);

        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
    }

    @Test
    void rejectingWitnessesRestoresDamageBeforeEnumeratingOtherAssignments() {
        var allocation = new ToolCapacityAllocation(
                new ToolCapacityAllocation.Supply[] {
                        new ToolCapacityAllocation.Supply(1, 3, 1),
                        new ToolCapacityAllocation.Supply(1, 3, 0)
                },
                new ToolCapacityAllocation.Demand[] {
                        new ToolCapacityAllocation.Demand(1, 1),
                        new ToolCapacityAllocation.Demand(1, 2)
                },
                (row, supply) -> true);
        var assignments = new HashSet<List<Integer>>();
        for (int witness = 0; witness < 5; witness++) {
            finish(allocation, 128);
            assertFalse(allocation.inconclusive());
            if (!allocation.feasible()) {
                break;
            }
            var supplies = allocation.operations().stream().map(ToolCapacityAllocation.Operation::supply).toList();
            assertTrue(assignments.add(supplies), "Rejected witness was produced twice");
            allocation.rejectSolution();
        }

        assertTrue(allocation.complete());
        assertFalse(allocation.feasible());
        assertEquals(Set.of(List.of(0, 0), List.of(0, 1), List.of(1, 0), List.of(1, 1)), assignments);
    }

    @Test
    void smallProblemsMatchAnIndependentPerOperationReference() {
        var supplyCases = List.of(
                new ToolCapacityAllocation.Supply[] {
                        new ToolCapacityAllocation.Supply(1, 3, 0),
                        new ToolCapacityAllocation.Supply(1, 3, 1)
                },
                new ToolCapacityAllocation.Supply[] {
                        new ToolCapacityAllocation.Supply(2, 2, 1),
                        new ToolCapacityAllocation.Supply(1, 4, 0)
                },
                new ToolCapacityAllocation.Supply[] {
                        new ToolCapacityAllocation.Supply(1, 1, 0),
                        new ToolCapacityAllocation.Supply(2, 3, 2)
                });
        for (var supplies : supplyCases) {
            for (int first = 0; first <= 2; first++) {
                for (int second = 0; second <= 2; second++) {
                    for (int firstDurability : new int[] { 1, 3 }) {
                        for (int secondDurability : new int[] { 1, 3 }) {
                            var demands = new ToolCapacityAllocation.Demand[] {
                                    new ToolCapacityAllocation.Demand(first, firstDurability),
                                    new ToolCapacityAllocation.Demand(second, secondDurability)
                            };
                            for (int mask = 0; mask < 16; mask++) {
                                int matches = mask;
                                var allocation = new ToolCapacityAllocation(supplies, demands,
                                        (row, supply) -> (matches & 1 << (row * supplies.length + supply)) != 0);
                                finish(allocation, 1024);
                                assertFalse(allocation.inconclusive());
                                assertEquals(referenceFeasible(supplies, demands, matches), allocation.feasible(),
                                        "Per-operation reference differs for mask=" + mask + ", demands=" + List.of(demands));
                            }
                        }
                    }
                }
            }
        }
    }

    private static int finish(ToolCapacityAllocation allocation, int maximumWork) {
        int used = 0;
        while (!allocation.complete() && used < maximumWork) {
            int work = allocation.advance(1);
            assertTrue(work >= 0 && work <= 1);
            assertTrue(work > 0 || allocation.complete(), "Pending allocation made no progress");
            used += work;
        }
        assertTrue(allocation.complete(), "Allocation exceeded its small deterministic work allowance");

        return used;
    }

    private static boolean referenceFeasible(ToolCapacityAllocation.Supply[] supplies, ToolCapacityAllocation.Demand[] demands, int matches) {
        int[] counts = new int[supplies.length];
        int[] damages = new int[supplies.length];
        for (int index = 0; index < supplies.length; index++) {
            counts[index] = supplies[index].count();
            damages[index] = supplies[index].damage();
        }

        return referenceFeasible(supplies, demands, matches, 0, demands[0].operations(), counts, damages);
    }

    private static boolean referenceFeasible(ToolCapacityAllocation.Supply[] supplies, ToolCapacityAllocation.Demand[] demands, int matches, int row, long remaining, int[] counts, int[] damages) {
        if (remaining == 0) {
            return row + 1 == demands.length || referenceFeasible(
                    supplies, demands, matches, row + 1, demands[row + 1].operations(), counts, damages);
        }
        for (int supply = 0; supply < supplies.length; supply++) {
            if (counts[supply] == 0 || (matches & 1 << (row * supplies.length + supply)) == 0) {
                continue;
            }
            int[] nextCounts = counts.clone();
            int[] nextDamages = damages.clone();
            nextDamages[supply] += demands[row].durability();
            if (nextDamages[supply] >= supplies[supply].maximumDamage()) {
                nextCounts[supply]--;
                nextDamages[supply] = 0;
            }
            if (referenceFeasible(supplies, demands, matches, row, remaining - 1, nextCounts, nextDamages)) {
                return true;
            }
        }

        return false;
    }
}
