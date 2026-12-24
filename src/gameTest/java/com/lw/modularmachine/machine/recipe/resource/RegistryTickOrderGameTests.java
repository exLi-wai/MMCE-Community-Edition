package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Runtime coverage for the resource ordering branch used by the tick registry. */
@GameTestHolder("mmcece_fe_io_lifecycle")
@PrefixGameTestTemplate(false)
public final class RegistryTickOrderGameTests {

    private static final List<Integer> CANONICAL = List.of(-1, 0, 1);

    private RegistryTickOrderGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void pendingResourceResumesBeforeResourcesPreparedOnThePreviousAttempt(GameTestHelper helper) {
        var work = new TickOutputWork();
        var runIds = List.of(UUID.randomUUID());
        var firstCalls = new ArrayList<Integer>();
        var first = RecipeResourceExecutionRegistry.prepareOrderedTick(
                work,
                10,
                runIds,
                work.resourceOrder(10, runIds, CANONICAL),
                token -> {
                    firstCalls.add(token);
                    return token == 0 ? attempt(RecipeResourceExecution.TickStatus.PENDING) : readyAttempt();
                });

        helper.assertTrue(first.status() == RecipeResourceExecution.TickStatus.PENDING, "First pass should remain pending");
        helper.assertTrue(firstCalls.equals(List.of(-1, 0, 1)), "Initial pass did not finish the canonical visit");

        var resumedOrder = work.resourceOrder(11, runIds, CANONICAL);
        helper.assertTrue(resumedOrder.pending().equals(List.of(0)), "Pending token was not retained");
        helper.assertTrue(resumedOrder.remaining().equals(List.of(-1, 1)), "Canonical remainder was not retained");
        var resumedCalls = new ArrayList<Integer>();
        var resumed = RecipeResourceExecutionRegistry.prepareOrderedTick(
                work,
                11,
                runIds,
                resumedOrder,
                token -> {
                    resumedCalls.add(token);
                    return readyAttempt();
                });

        helper.assertTrue(resumed.status() == RecipeResourceExecution.TickStatus.READY, "Resumed pass should be ready");
        helper.assertTrue(resumedCalls.equals(List.of(0, -1, 1)), "Pending token was not resumed first");
        helper.assertTrue(resumed.prepared().hasWork(), "Ready resources were not collected for this pass");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void staleTriggeredItemClearsPendingBatchBeforeOtherResourcesAreRetried(GameTestHelper helper) {
        var work = new TickOutputWork();
        var runIds = List.of(UUID.randomUUID());
        work.deferResourceOrder(20, runIds, List.of(-1, 1));
        var order = work.resourceOrder(21, runIds, CANONICAL);
        var calls = new ArrayList<Integer>();
        var result = RecipeResourceExecutionRegistry.prepareOrderedTick(
                work,
                21,
                runIds,
                order,
                token -> {
                    calls.add(token);
                    return attempt(token == -1 ? RecipeResourceExecution.TickStatus.STALE : RecipeResourceExecution.TickStatus.PENDING);
                });

        helper.assertTrue(
                result.status() == RecipeResourceExecution.TickStatus.STALE,
                "Stale must invalidate the batch immediately");
        helper.assertTrue(calls.equals(List.of(-1)), "Resources after the stale trigger were visited");
        helper.assertTrue(work.resourceOrder(22, runIds, CANONICAL).pending().isEmpty(), "Stale order was not cleared");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void pendingCanDelayButDoesNotEraseAConcreteResourceFailure(GameTestHelper helper) {
        var work = new TickOutputWork();
        var runIds = List.of(UUID.randomUUID());
        work.deferResourceOrder(30, runIds, List.of(0, 1));
        var first = RecipeResourceExecutionRegistry.prepareOrderedTick(
                work,
                31,
                runIds,
                work.resourceOrder(31, runIds, CANONICAL),
                token -> token == 0 ? attempt(RecipeResourceExecution.TickStatus.MISSING_INPUT) : attempt(RecipeResourceExecution.TickStatus.PENDING));

        helper.assertTrue(
                first.status() == RecipeResourceExecution.TickStatus.PENDING,
                "Pending planning should defer a concrete failure");
        helper.assertTrue(
                work.resourceOrder(32, runIds, CANONICAL).pending().equals(List.of(1)),
                "Pending token was not retained after failure");

        var second = RecipeResourceExecutionRegistry.prepareOrderedTick(
                work,
                32,
                runIds,
                work.resourceOrder(32, runIds, CANONICAL),
                token -> token == 0 ? attempt(RecipeResourceExecution.TickStatus.MISSING_INPUT) : readyAttempt());

        helper.assertTrue(
                second.status() == RecipeResourceExecution.TickStatus.MISSING_INPUT,
                "Concrete failure was lost after pending resumed");
        helper.assertTrue(
                work.resourceOrder(33, runIds, CANONICAL).pending().isEmpty(),
                "Completed failure left a stale order");
        helper.succeed();
    }

    private static RecipeResourceExecutionRegistry.TickAttempt attempt(RecipeResourceExecution.TickStatus status) {
        return new RecipeResourceExecutionRegistry.TickAttempt(
                RecipeResourceDefinitions.ITEM,
                status == RecipeResourceExecution.TickStatus.PENDING ? RecipeResourceExecution.TickResult.pending() : RecipeResourceExecution.TickResult.failed(status));
    }

    private static RecipeResourceExecutionRegistry.TickAttempt readyAttempt() {
        return new RecipeResourceExecutionRegistry.TickAttempt(
                RecipeResourceDefinitions.ITEM,
                RecipeResourceExecution.TickResult.ready(new PreparedRecipeResource() {

                    @Override
                    public void acquire() {}

                    @Override
                    public void resolve(boolean commit) {}
                }));
    }
}
