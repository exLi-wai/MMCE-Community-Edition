package com.lw.modularmachine.machine.recipe.execution;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickOutputWorkResourceOrderTest {

    private static final List<Integer> CANONICAL = List.of(-1, 0, 1, 2);

    @Test
    void onlyPreviouslyPendingResourcesResumeBeforeFreshResources() {
        var work = new TickOutputWork();
        var batch = List.of(UUID.randomUUID(), UUID.randomUUID());

        var first = work.resourceOrder(10, batch, CANONICAL);
        assertTrue(first.pending().isEmpty());
        assertEquals(CANONICAL, first.remaining());

        work.deferResourceOrder(10, batch, List.of(1, 2));
        var resumed = work.resourceOrder(11, batch, CANONICAL);
        assertEquals(List.of(1, 2), resumed.pending());
        assertEquals(List.of(-1, 0), resumed.remaining());
    }

    @Test
    void runBatchesKeepIndependentPendingOrder() {
        var work = new TickOutputWork();
        var firstBatch = List.of(UUID.randomUUID());
        var secondBatch = List.of(UUID.randomUUID(), UUID.randomUUID());
        work.deferResourceOrder(20, firstBatch, List.of(2));

        var first = work.resourceOrder(21, firstBatch, CANONICAL);
        var second = work.resourceOrder(21, secondBatch, CANONICAL);
        assertEquals(List.of(2), first.pending());
        assertEquals(CANONICAL, second.remaining());
        assertTrue(second.pending().isEmpty());
    }

    @Test
    void changedEligibilityDropsMissingPendingResources() {
        var work = new TickOutputWork();
        var batch = List.of(UUID.randomUUID());
        work.deferResourceOrder(30, batch, List.of(1, 2));

        var current = work.resourceOrder(31, batch, List.of(-1, 0, 2));
        assertEquals(List.of(2), current.pending());
        assertEquals(List.of(-1, 0), current.remaining());
    }

    @Test
    void skippedOwnersExpireOldResourceOrder() {
        var work = new TickOutputWork();
        var batch = List.of(UUID.randomUUID());
        work.deferResourceOrder(40, batch, List.of(1));
        work.begin(42);

        var resumed = work.resourceOrder(42, batch, CANONICAL);
        assertTrue(resumed.pending().isEmpty());
        assertEquals(CANONICAL, resumed.remaining());
    }

    @Test
    void completedBatchStartsFromCanonicalOrderAgain() {
        var work = new TickOutputWork();
        var batch = List.of(UUID.randomUUID());
        work.deferResourceOrder(50, batch, List.of(2));
        assertEquals(List.of(2), work.resourceOrder(51, batch, CANONICAL).pending());
        work.completeResourceOrder(batch);

        var next = work.resourceOrder(52, batch, CANONICAL);
        assertTrue(next.pending().isEmpty());
        assertEquals(CANONICAL, next.remaining());
    }
}
