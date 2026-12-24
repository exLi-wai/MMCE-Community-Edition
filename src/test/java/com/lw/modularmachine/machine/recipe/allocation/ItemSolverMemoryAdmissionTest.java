package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemSolverMemoryAdmissionTest {

    @Test
    void fifoWaiterCannotBeOvertakenByASmallerWorkingSet() {
        var pool = new ItemSolverMemoryAdmission.Pool(100, 100);
        try (var active = pool.request(70, () -> {});
                var first = pool.request(60, () -> {});
                var later = pool.request(20, () -> {})) {
            assertTrue(active.acquire());
            assertFalse(first.acquire());
            assertFalse(later.acquire());
            assertEquals(2, pool.waitingCount());
            assertEquals(70, pool.reservedBytes());
            active.close();
            assertFalse(later.acquire());
            assertTrue(first.acquire());
            assertTrue(later.acquire());
            assertEquals(80, pool.reservedBytes());
        }
        assertEquals(0, pool.reservedBytes());
        assertEquals(0, pool.waitingCount());
    }

    @Test
    void abandonedWaiterIsRemovedImmediatelyAndCloseIsIdempotent() {
        var pool = new ItemSolverMemoryAdmission.Pool(100, 100);
        try (var active = pool.request(70, () -> {});
                var abandoned = pool.request(60, () -> {});
                var next = pool.request(20, () -> {})) {
            assertTrue(active.acquire());
            assertFalse(abandoned.acquire());
            assertFalse(next.acquire());
            abandoned.close();
            abandoned.close();
            assertTrue(next.acquire());
            assertEquals(0, pool.waitingCount());
            assertEquals(90, pool.reservedBytes());
        }
        assertEquals(0, pool.reservedBytes());
    }

    @Test
    void largerThanPoolLegalProblemRunsExclusivelyAndDoesNotStarve() {
        var pool = new ItemSolverMemoryAdmission.Pool(100, 100);
        try (var active = pool.request(20, () -> {});
                var large = pool.request(1000, () -> {});
                var later = pool.request(1, () -> {})) {
            assertTrue(active.acquire());
            assertFalse(large.acquire());
            assertFalse(later.acquire());
            active.close();
            assertTrue(large.acquire());
            assertFalse(later.acquire());
            assertEquals(1000, pool.reservedBytes());
            large.close();
            assertTrue(later.acquire());
        }
    }

    @Test
    void onlyConsumedWitnessesCanBecomeReclaimableCaches() {
        var pool = new ItemSolverMemoryAdmission.Pool(100, 100);
        int[] reclaimed = { 0 };
        try (var witness = pool.request(80, () -> reclaimed[0]++);
                var next = pool.request(60, () -> {})) {
            assertTrue(witness.acquire());
            assertFalse(next.acquire());
            assertEquals(0, reclaimed[0]);
            witness.cache();
            assertEquals(1, reclaimed[0]);
            assertFalse(witness.active());
            assertTrue(next.acquire());
            assertEquals(60, pool.reservedBytes());
        }
        assertEquals(0, pool.reservedBytes());
    }

    @Test
    void waitingSolverAllocatesNoGraphAndResumesTheSameProblemAfterAdmission() {
        var pool = new ItemSolverMemoryAdmission.Pool(100, 100);
        int[] probes = { 0 };
        try (var blocker = pool.request(100, () -> {});
                var solver = new ItemCapacityAllocation(new long[] { 1, 1 }, new long[] { 1, 1 }, (row, supply) -> {
                    probes[0]++;
                    return row == 0 || supply == 0;
                }, null, 0, pool)) {
            assertTrue(blocker.acquire());
            assertEquals(0, solver.advance(64));
            assertEquals(0, probes[0]);
            assertFalse(solver.complete());
            assertThrows(IllegalStateException.class, solver::feasible);
            blocker.close();
            int visits = 0;
            while (!solver.complete()) {
                int work = solver.advance(1);
                assertEquals(1, work);
                assertTrue(++visits < 1000);
            }
            assertTrue(solver.feasible());
            assertEquals(1, solver.allocated(0, 1));
            assertEquals(1, solver.allocated(1, 0));
            assertTrue(pool.reservedBytes() > 100, "The legal oversized linear proof proceeds exclusively");
        }
        assertEquals(0, pool.reservedBytes());
    }

    @Test
    void solverWarmCacheIsEvictedOnlyAfterTheCallerConsumedItsWitness() {
        var pool = new ItemSolverMemoryAdmission.Pool(5000, 5000);
        try (var solver = new ItemCapacityAllocation(new long[] { 2 }, new long[] { 1 }, (row, supply) -> true,
                null, 0, pool);
                var next = pool.request(4000, () -> {})) {
            while (!solver.complete()) {
                solver.advance(32);
            }
            assertFalse(next.acquire());
            assertEquals(1, solver.allocated(0, 0));
            solver.cacheForReuse();
            assertFalse(solver.reusable());
            assertThrows(IllegalStateException.class, () -> solver.allocated(0, 0));
            assertTrue(next.acquire());
        }
        assertEquals(0, pool.reservedBytes());
    }

    @Test
    void matcherFailureReleasesItsMemoryBeforePropagatingTheOriginalFailure() {
        var pool = new ItemSolverMemoryAdmission.Pool(10000, 10000);
        try (var solver = new ItemCapacityAllocation(new long[] { 1 }, new long[] { 1 }, (row, supply) -> {
            throw new IllegalArgumentException("bad matcher");
        }, null, 0, pool)) {
            var failure = assertThrows(IllegalArgumentException.class, () -> solver.advance(100));
            assertEquals("bad matcher", failure.getMessage());
            assertEquals(0, pool.reservedBytes());
            assertEquals(0, pool.waitingCount());
        }
    }
}
