package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.ConditionRecipeExecution.Pending;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ConditionRecipeExecutionTest {

    private static final class FailingCondition implements ConditionRecipeExecution.Planning {

        private final RuntimeException failure;
        private int closes;

        FailingCondition(RuntimeException failure) {
            this.failure = failure;
        }

        @Override
        public Status status() {
            return Status.PENDING;
        }

        @Override
        public Progress advance(int budget) {
            throw failure;
        }

        @Override
        public boolean missingHatch() {
            throw new AssertionError();
        }

        @Override
        public boolean witnessCurrent() {
            throw new AssertionError();
        }

        @Override
        public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
            throw new AssertionError();
        }

        @Override
        public void close() {
            closes++;
        }
    }

    @Test
    void staleConditionClosesAndCannotBeReusedOrSpendMoreWorkThisTick() {
        var work = new TickOutputWork();
        var run = UUID.randomUUID();
        var condition = new FailingCondition(new UpgradeRecipeCheckHandlers.StaleException());
        var failed = work.visit(1, Pending.class, run, plan -> true, () -> new Pending(null, List.of(), condition, 1));
        assertEquals(TickResult.failed(TickStatus.STALE), failed.result(null));
        assertFalse(failed.pending());
        assertEquals(1, condition.closes);

        var retry = new FailingCondition(new UpgradeRecipeCheckHandlers.StaleException());
        var next = work.visit(
                1,
                Pending.class,
                run,
                plan -> plan.matches(null, List.of(), 1),
                () -> new Pending(null, List.of(), retry, 1));
        assertNotSame(failed, next);
        assertEquals(1, condition.closes);
        assertEquals(TickResult.pending(), next.result(null));
        assertEquals(0, retry.closes);
        // A different run services the queued retry before its own work.
        var other = new FailingCondition(new IllegalStateException("no budget left for this run"));
        var otherRun = UUID.randomUUID();
        var waiting = work.visit(2, Pending.class, otherRun, plan -> true, () -> new Pending(null, List.of(), other, 2));
        assertEquals(TickResult.pending(), waiting.result(null));
        assertEquals(TickResult.failed(TickStatus.STALE), next.result(null));
        assertEquals(1, retry.closes);
    }

    @Test
    void unexpectedConditionFailureStillPropagates() {
        var work = new TickOutputWork();
        var failure = new IllegalStateException("condition failed");
        var condition = new FailingCondition(failure);
        var run = UUID.randomUUID();
        assertSame(
                failure,
                assertThrows(
                        IllegalStateException.class,
                        () -> work.visit(1, Pending.class, run, plan -> true, () -> new Pending(null, List.of(), condition, 1))));
        assertEquals(1, condition.closes);
    }
}
