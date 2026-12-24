package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntFunction;

/** The installed resource registry requires the actual server bootstrap. */
@GameTestHolder("mmcece_resource_cleanup")
@PrefixGameTestTemplate(false)
public final class RegistryPreparationCleanupGameTests {

    private RegistryPreparationCleanupGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void pendingAfterReadyReleasesEveryMaterializedParticipant(GameTestHelper helper) {
        var first = new RecordingParticipant(helper);
        var last = new RecordingParticipant(helper);
        var result = tick(token -> token == 1 ? pending() : ready(token == 0 ? first : last));

        helper.assertTrue(result.status() == RecipeResourceExecution.TickStatus.PENDING, "The batch should remain pending");
        helper.assertTrue(first.resolved == 1 && last.resolved == 1, "Pending discarded a materialized participant without resolving it");
        helper.assertTrue(first.acquired + last.acquired == 0, "Read-only pending preparation acquired resources");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void readyAfterAnEarlierConcreteFailureIsStillReleased(GameTestHelper helper) {
        var first = new RecordingParticipant(helper);
        var last = new RecordingParticipant(helper);
        var result = tick(token -> token == 1 ? failed(RecipeResourceExecution.TickStatus.INSUFFICIENT) : ready(token == 0 ? first : last));

        helper.assertTrue(result.status() == RecipeResourceExecution.TickStatus.INSUFFICIENT, "The concrete resource failure was lost");
        helper.assertTrue(first.resolved == 1 && last.resolved == 1, "A READY participant after the blocked result was leaked");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void staleReleasesEarlierReadyAndDoesNotConstructLaterParticipants(GameTestHelper helper) {
        var first = new RecordingParticipant(helper);
        var calls = new ArrayList<Integer>();
        var result = tick(token -> {
            calls.add(token);
            return token == 0 ? ready(first) : failed(RecipeResourceExecution.TickStatus.STALE);
        });

        helper.assertTrue(result.status() == RecipeResourceExecution.TickStatus.STALE, "The batch should report stale");
        helper.assertTrue(calls.equals(List.of(0, 1)), "A strategy after the stale result was constructed");
        helper.assertTrue(first.resolved == 1, "Stale did not release its earlier participant");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void throwingLaterPreparationReleasesEarlierReadyAndPreservesTheFailure(GameTestHelper helper) {
        var first = new RecordingParticipant(helper);
        var failure = new IllegalArgumentException("later preparation failed");
        var calls = new ArrayList<Integer>();
        var actual = expectFailure(helper, () -> tick(token -> {
            calls.add(token);
            if (token == 1) {
                throw failure;
            }
            return ready(first);
        }));

        helper.assertTrue(actual == failure, "Cleanup replaced the original preparation failure");
        helper.assertTrue(calls.equals(List.of(0, 1)), "A strategy after the throwing preparation was constructed");
        helper.assertTrue(first.resolved == 1, "Throwing preparation did not release its earlier participant");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void resumedPendingStopsBeforeFreshStrategiesAndReleasesItsReadyPeer(GameTestHelper helper) {
        var work = new TickOutputWork();
        var runIds = List.of(UUID.randomUUID());
        var canonical = List.of(0, 1, 2);
        work.deferResourceOrder(10, runIds, List.of(0, 1));
        var first = new RecordingParticipant(helper);
        var calls = new ArrayList<Integer>();
        var result = RecipeResourceExecutionRegistry.prepareOrderedTick(
                work, 11, runIds, work.resourceOrder(11, runIds, canonical), token -> {
                    calls.add(token);
                    return token == 0 ? ready(first) : pending();
                });

        helper.assertTrue(result.status() == RecipeResourceExecution.TickStatus.PENDING, "The resumed batch should remain pending");
        helper.assertTrue(calls.equals(List.of(0, 1)), "Fresh strategies ran before resumed pending work completed");
        helper.assertTrue(first.resolved == 1, "Pending did not release its ready peer");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void successfulAggregateTransfersOwnershipUntilTheCallerResolvesIt(GameTestHelper helper) {
        var participants = List.of(new RecordingParticipant(helper), new RecordingParticipant(helper), new RecordingParticipant(helper));
        var result = tick(token -> ready(participants.get(token)));

        helper.assertTrue(result.status() == RecipeResourceExecution.TickStatus.READY, "The complete batch should be ready");
        helper.assertTrue(result.prepared().hasWork(), "The complete aggregate lost its participants");
        helper.assertTrue(participants.stream().allMatch(value -> value.resolved == 0 && value.acquired == 0),
                "Registry resolved or acquired a participant whose ownership was returned to the caller");
        result.prepared().resolve(false);
        helper.assertTrue(participants.stream().allMatch(value -> value.resolved == 1 && value.acquired == 0),
                "Caller rollback did not resolve each returned participant exactly once");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void cleanupFailureDoesNotSkipRemainingObservationsOrReplaceTheOriginalException(GameTestHelper helper) {
        var first = new RecordingParticipant(helper);
        var second = new RecordingParticipant(helper);
        first.cleanupFailure = new IllegalStateException("cleanup failed");
        var failure = new IllegalArgumentException("preparation failed");
        var actual = expectFailure(helper, () -> tick(token -> {
            if (token == 2) {
                throw failure;
            }
            return ready(token == 0 ? first : second);
        }));

        helper.assertTrue(actual == failure, "Cleanup replaced the original exception");
        helper.assertTrue(actual.getSuppressed().length == 1 && actual.getSuppressed()[0] == first.cleanupFailure,
                "The cleanup failure was not retained as a suppressed exception");
        helper.assertTrue(first.resolved == 1 && second.resolved == 1, "A failing cleanup skipped a later participant");
        helper.succeed();
    }

    private static RuntimeException expectFailure(GameTestHelper helper, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            return failure;
        }
        helper.fail("Preparation should have thrown");
        throw new IllegalStateException("Unreachable");
    }

    private static RecipeResourceExecutionRegistry.TickPreparation tick(IntFunction<RecipeResourceExecutionRegistry.TickAttempt> prepare) {
        var work = new TickOutputWork();
        var runIds = List.of(UUID.randomUUID());
        return RecipeResourceExecutionRegistry.prepareOrderedTick(
                work, 10, runIds, work.resourceOrder(10, runIds, List.of(0, 1, 2)), prepare);
    }

    private static RecipeResourceExecutionRegistry.TickAttempt ready(PreparedRecipeResource participant) {
        return new RecipeResourceExecutionRegistry.TickAttempt(null, RecipeResourceExecution.TickResult.ready(participant));
    }

    private static RecipeResourceExecutionRegistry.TickAttempt pending() {
        return new RecipeResourceExecutionRegistry.TickAttempt(null, RecipeResourceExecution.TickResult.pending());
    }

    private static RecipeResourceExecutionRegistry.TickAttempt failed(RecipeResourceExecution.TickStatus status) {
        return new RecipeResourceExecutionRegistry.TickAttempt(null, RecipeResourceExecution.TickResult.failed(status));
    }

    private static final class RecordingParticipant implements PreparedRecipeResource {

        private final GameTestHelper helper;
        private int acquired;
        private int resolved;
        private RuntimeException cleanupFailure;

        private RecordingParticipant(GameTestHelper helper) {
            this.helper = helper;
        }

        @Override
        public void acquire() {
            acquired++;
        }

        @Override
        public void resolve(boolean commit) {
            helper.assertTrue(!commit, "Discarding a participant cannot commit writes");
            helper.assertTrue(resolved == 0, "A discarded participant must resolve exactly once");
            resolved++;
            if (cleanupFailure != null) {
                throw cleanupFailure;
            }
        }
    }
}
