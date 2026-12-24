package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ToolCapacityHallBoundTest {

    @AfterEach
    void closeOwnedSolvers() {
        ItemSolverTestResources.closeAll();
    }

    @Test
    void elevenRowsCannotShareTenOneUseToolsDespiteUnrelatedSurplus() {
        var allocation = oneUseSubsetProblem(100_000);
        int used = finish(allocation, 1, 4096);
        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
        assertTrue(used < 4096, "The root shared-subset proof did not finish before exact permutation search");
    }

    @Test
    void overlappingRowsCanViolateHallWithoutSharingOneIdenticalMatcher() {
        var supplies = oneUseSupplies(5);
        var demands = new ToolCapacityAllocation.Demand[5];
        for (int row = 0; row < demands.length; row++) {
            demands[row] = new ToolCapacityAllocation.Demand(1, 100);
        }
        ToolCapacityAllocation.Matches matches = (row, slot) -> switch (row) {
            case 0, 1 -> slot < 2;
            case 2 -> slot == 1 || slot == 2;
            case 3 -> slot == 0 || slot == 2;
            default -> slot >= 3;
        };
        var allocation = new ToolCapacityAllocation(supplies, demands, matches);
        finish(allocation, 1, 4096);
        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
    }

    @Test
    void aFeasibleRelaxationStillRunsTheOrderedDurabilitySearch() {
        var supplies = new ToolCapacityAllocation.Supply[] { new ToolCapacityAllocation.Supply(1, 10, 0) };
        var demands = new ToolCapacityAllocation.Demand[] {
                new ToolCapacityAllocation.Demand(1, 9),
                new ToolCapacityAllocation.Demand(2, 2)
        };
        // With d_min=2 the relaxation offers five operations, but the first
        // 9-damage operation leaves only one final 2-damage operation available.
        var relaxed = ItemSolverTestResources.track(new ItemCapacityAllocation(new long[] { 5 }, new long[] { 1, 2 }, (row, slot) -> true));
        while (!relaxed.complete()) {
            relaxed.advance(1);
        }
        assertTrue(relaxed.feasible());
        var allocation = new ToolCapacityAllocation(supplies, demands, (row, slot) -> true);
        finish(allocation, 1, 4096);
        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
    }

    @Test
    void mixedDurabilitiesAndAnAlreadyDamagedFirstToolRemainOptimistic() {
        var supplies = new ToolCapacityAllocation.Supply[] {
                new ToolCapacityAllocation.Supply(2, 10, 8),
                new ToolCapacityAllocation.Supply(1, 4, 1)
        };
        var demands = new ToolCapacityAllocation.Demand[] {
                new ToolCapacityAllocation.Demand(1, 7),
                new ToolCapacityAllocation.Demand(5, 1),
                new ToolCapacityAllocation.Demand(1, 4)
        };
        ToolCapacityAllocation.Matches matches = (row, slot) -> row != 2 || slot == 1;
        assertTrue(referenceFeasible(supplies, demands, matches));
        var allocation = new ToolCapacityAllocation(supplies, demands, matches);
        finish(allocation, 1, 10_000);
        assertWitness(allocation, supplies, demands, matches);
    }

    @Test
    void demandTotalsAboveLongMaximumKeepPerRowCapacityProofs() {
        var supplies = new ToolCapacityAllocation.Supply[] {
                new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
                new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
                new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0)
        };
        var demands = new ToolCapacityAllocation.Demand[] {
                new ToolCapacityAllocation.Demand(Long.MAX_VALUE, 1),
                new ToolCapacityAllocation.Demand(1, 1)
        };
        var allocation = new ToolCapacityAllocation(supplies, demands, (row, slot) -> true);
        finish(allocation, 1, 10_000);
        assertWitness(allocation, supplies, demands, (row, slot) -> true);
    }

    @Test
    void aLongDemandSubsetCannotBorrowFromOtherMatchedGroups() {
        long capacity = (long) Integer.MAX_VALUE * Integer.MAX_VALUE;
        var supplies = new ToolCapacityAllocation.Supply[] {
                new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
                new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0),
                new ToolCapacityAllocation.Supply(Integer.MAX_VALUE, Integer.MAX_VALUE, 0)
        };
        var demands = new ToolCapacityAllocation.Demand[] {
                new ToolCapacityAllocation.Demand(capacity / 2 + 1, 1),
                new ToolCapacityAllocation.Demand(capacity / 2 + 1, 1),
                new ToolCapacityAllocation.Demand(capacity, 1)
        };
        var allocation = new ToolCapacityAllocation(supplies, demands, (row, slot) -> row == 2 ? slot > 0 : slot == 0);
        finish(allocation, 1, 4096);
        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
    }

    @Test
    void rootRelaxationUsesOwnerWorkAndNeverConvertsProofExhaustionIntoNoMatch() {
        var limited = oneUseSubsetProblem(32);
        assertEquals(0, limited.advance(0));
        assertFalse(limited.complete());
        assertThrows(IllegalStateException.class, limited::feasible);
        finish(limited, 1, 64);
        assertTrue(limited.inconclusive());
        assertThrows(IllegalStateException.class, limited::feasible);
        assertThrows(IllegalStateException.class, limited::operations);
        var enough = oneUseSubsetProblem(4096);
        finish(enough, 1, 4096);
        assertFalse(enough.inconclusive());
        assertFalse(enough.feasible());
    }

    @Test
    void eachMatcherInspectionRemainsInsideTheOneWorkContinuation() {
        var supplies = oneUseSupplies(5);
        var demands = new ToolCapacityAllocation.Demand[] {
                new ToolCapacityAllocation.Demand(1, 100),
                new ToolCapacityAllocation.Demand(1, 100),
                new ToolCapacityAllocation.Demand(1, 100),
                new ToolCapacityAllocation.Demand(1, 100)
        };
        int[] comparisons = { 0 };
        var allocation = new ToolCapacityAllocation(supplies, demands, (row, slot) -> {
            comparisons[0]++;
            return slot < 3;
        });
        assertEquals(0, allocation.advance(0));
        assertEquals(0, comparisons[0]);
        for (int work = 0; work < 4096 && !allocation.complete(); work++) {
            int before = comparisons[0];
            int used = allocation.advance(1);
            assertTrue(used >= 0 && used <= 1);
            assertTrue(comparisons[0] - before <= used, "Matcher work escaped the root solver budget");
        }
        assertTrue(allocation.complete());
        assertFalse(allocation.inconclusive());
        assertFalse(allocation.feasible());
        assertTrue(comparisons[0] > 0);
    }

    @Test
    void acceptingTheRelaxationDoesNotDiscardExactAlternativeWitnesses() {
        var supplies = new ToolCapacityAllocation.Supply[] {
                new ToolCapacityAllocation.Supply(1, 3, 1),
                new ToolCapacityAllocation.Supply(1, 3, 0)
        };
        var demands = new ToolCapacityAllocation.Demand[] {
                new ToolCapacityAllocation.Demand(1, 1),
                new ToolCapacityAllocation.Demand(1, 2)
        };
        var allocation = new ToolCapacityAllocation(supplies, demands, (row, slot) -> true);
        var witnesses = new HashSet<List<Integer>>();
        for (int witness = 0; witness < 8; witness++) {
            finish(allocation, 1, 10_000);
            assertFalse(allocation.inconclusive());
            if (!allocation.feasible()) {
                break;
            }
            assertWitness(allocation, supplies, demands, (row, slot) -> true);
            assertTrue(witnesses.add(allocation.operations().stream().map(ToolCapacityAllocation.Operation::supply).toList()));
            allocation.rejectSolution();
        }
        assertTrue(allocation.complete());
        assertFalse(allocation.feasible());
        assertEquals(Set.of(List.of(0, 0), List.of(0, 1), List.of(1, 0), List.of(1, 1)), witnesses);
    }

    @Test
    void seededSmallProblemsAgreeWithIndependentPerOperationEnumeration() {
        var random = new Random(0x7a11b0L);
        for (int sample = 0; sample < 500; sample++) {
            int slots = 1 + random.nextInt(3);
            int rows = 2 + random.nextInt(2);
            var supplies = new ToolCapacityAllocation.Supply[slots];
            var demands = new ToolCapacityAllocation.Demand[rows];
            var edges = new boolean[rows][slots];
            for (int slot = 0; slot < slots; slot++) {
                int maximum = 1 + random.nextInt(6);
                supplies[slot] = new ToolCapacityAllocation.Supply(1 + random.nextInt(2), maximum, random.nextInt(maximum));
            }
            for (int row = 0; row < rows; row++) {
                demands[row] = new ToolCapacityAllocation.Demand(random.nextInt(3), 1 + random.nextInt(8));
                for (int slot = 0; slot < slots; slot++) {
                    edges[row][slot] = random.nextBoolean();
                }
            }
            ToolCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
            boolean expected = referenceFeasible(supplies, demands, matches);
            var allocation = new ToolCapacityAllocation(supplies, demands, matches);
            finish(allocation, 1 + sample % 7, 100_000);
            assertFalse(allocation.inconclusive(), "Small reference sample exhausted its proof: " + sample);
            assertEquals(expected, allocation.feasible(), "sample=" + sample);
            if (expected) {
                assertWitness(allocation, supplies, demands, matches);
            }
        }
    }

    private static ToolCapacityAllocation oneUseSubsetProblem(long proofLimit) {
        var demands = new ToolCapacityAllocation.Demand[12];
        for (int row = 0; row < demands.length; row++) {
            demands[row] = new ToolCapacityAllocation.Demand(1, 100);
        }

        return new ToolCapacityAllocation(oneUseSupplies(12), demands, (row, slot) -> row < 11 ? slot < 10 : slot >= 10, proofLimit);
    }

    private static ToolCapacityAllocation.Supply[] oneUseSupplies(int count) {
        var supplies = new ToolCapacityAllocation.Supply[count];
        for (int slot = 0; slot < count; slot++) {
            supplies[slot] = new ToolCapacityAllocation.Supply(1, 10, 0);
        }

        return supplies;
    }

    private static int finish(ToolCapacityAllocation allocation, int budget, int maximumWork) {
        int used = 0;
        for (int visit = 0; !allocation.complete() && used < maximumWork && visit < maximumWork + 1; visit++) {
            int work = allocation.advance(Math.min(budget, maximumWork - used));
            assertTrue(work >= 0 && work <= budget);
            assertTrue(work > 0 || allocation.complete(), "Pending tool proof stopped making progress");
            used += work;
        }
        assertTrue(allocation.complete(), "Tool proof exceeded its explicit test work ceiling");

        return used;
    }

    private static void assertWitness(ToolCapacityAllocation allocation, ToolCapacityAllocation.Supply[] supplies, ToolCapacityAllocation.Demand[] demands, ToolCapacityAllocation.Matches matches) {
        assertFalse(allocation.inconclusive());
        assertTrue(allocation.feasible());
        var counts = new int[supplies.length];
        var damages = new int[supplies.length];
        var touched = new boolean[supplies.length];
        var paid = new long[demands.length];
        for (int slot = 0; slot < supplies.length; slot++) {
            counts[slot] = supplies[slot].count();
            damages[slot] = supplies[slot].damage();
        }
        int previousRow = -1;
        for (var operation : allocation.operations()) {
            int row = operation.row();
            int slot = operation.supply();
            assertTrue(row >= previousRow && row < demands.length);
            assertTrue(matches.test(row, slot));
            assertEquals(demands[row].durability(), operation.durability());
            paid[row] = Math.addExact(paid[row], operation.amount());
            long remaining = operation.amount();
            while (remaining > 0) {
                assertTrue(counts[slot] > 0, "Exact witness used an exhausted physical tool stack");
                long untilBreak = 1 + ((long) supplies[slot].maximumDamage() - damages[slot] - 1) / operation.durability();
                if (remaining < untilBreak) {
                    damages[slot] = Math.toIntExact(damages[slot] + remaining * operation.durability());
                    touched[slot] = true;
                    remaining = 0;
                } else {
                    remaining -= untilBreak;
                    counts[slot]--;
                    damages[slot] = 0;
                    touched[slot] = false;
                    long perNew = 1 + ((long) supplies[slot].maximumDamage() - 1) / operation.durability();
                    long broken = remaining / perNew;
                    assertTrue(broken <= counts[slot]);
                    counts[slot] -= (int) broken;
                    remaining %= perNew;
                }
            }
            previousRow = row;
        }
        for (int row = 0; row < demands.length; row++) {
            assertEquals(demands[row].operations(), paid[row]);
        }
        for (int slot = 0; slot < supplies.length; slot++) {
            int reserved = supplies[slot].count() - counts[slot] + (touched[slot] ? 1 : 0);
            assertEquals(reserved, allocation.reservedItems(slot));
            assertEquals(supplies[slot].count() - reserved, allocation.remainingOrdinaryCapacity(slot));
        }
    }

    private static boolean referenceFeasible(ToolCapacityAllocation.Supply[] supplies, ToolCapacityAllocation.Demand[] demands, ToolCapacityAllocation.Matches matches) {
        int[] counts = new int[supplies.length];
        int[] damages = new int[supplies.length];
        for (int slot = 0; slot < supplies.length; slot++) {
            counts[slot] = supplies[slot].count();
            damages[slot] = supplies[slot].damage();
        }

        return referenceFeasible(supplies, demands, matches, 0, demands[0].operations(), counts, damages);
    }

    private static boolean referenceFeasible(ToolCapacityAllocation.Supply[] supplies, ToolCapacityAllocation.Demand[] demands, ToolCapacityAllocation.Matches matches, int row, long remaining, int[] counts, int[] damages) {
        if (remaining == 0) {
            return row + 1 == demands.length || referenceFeasible(
                    supplies, demands, matches, row + 1, demands[row + 1].operations(), counts, damages);
        }
        for (int slot = 0; slot < supplies.length; slot++) {
            if (counts[slot] == 0 || !matches.test(row, slot)) {
                continue;
            }
            int[] nextCounts = counts.clone();
            int[] nextDamages = damages.clone();
            nextDamages[slot] += demands[row].durability();
            if (nextDamages[slot] >= supplies[slot].maximumDamage()) {
                nextCounts[slot]--;
                nextDamages[slot] = 0;
            }
            if (referenceFeasible(supplies, demands, matches, row, remaining - 1, nextCounts, nextDamages)) {
                return true;
            }
        }

        return false;
    }
}
