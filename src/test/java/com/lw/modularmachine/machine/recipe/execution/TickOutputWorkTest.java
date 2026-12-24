package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.ResourceSnapshot;

import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.MapCodec;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class TickOutputWorkTest {

    private static class ItemPlan implements TickOutputWork.Plan {

        private final RecipePlanner.Session<String> session = RecipePlanner.prepareOutputs(
                new ResourceSnapshot<>(
                        1,
                        Map.of(),
                        Collections.nCopies(160, new ResourceSnapshot.OutputSlot<>("dust", 63, 64))),
                RecipeCandidate.outputOnly("test", List.of(new RecipeCandidate.Output<>("dust", 80))));
        private RecipePlanner.Status state = RecipePlanner.Status.BUDGET_EXHAUSTED;
        int work;

        @Override
        public int advance(int budget) {
            var result = session.advance(budget);
            state = result.status();
            work += result.workUsed();
            return result.workUsed();
        }

        @Override
        public boolean pending() {
            return state == RecipePlanner.Status.BUDGET_EXHAUSTED;
        }
    }

    private static final class FluidPlan extends ItemPlan {}

    private static final class ChemicalPlan extends ItemPlan {}

    private static RecipeResourceType<String> resource(String name) {
        return new RecipeResourceType<>(
                ResourceLocation.withDefaultNamespace(name),
                String.class,
                MapCodec.unit(""),
                "",
                data -> !data.isEmpty(),
                data -> false);
    }

    @Test
    void samePlanClassKeepsSeparateResourceProgressWithinOneAllowance() {
        var work = new TickOutputWork();
        var run = UUID.randomUUID();
        var first = resource("first");
        var second = resource("second");
        var a = work.visit(1, ItemPlan.class, first, run, plan -> true, ItemPlan::new);
        var b = work.visit(1, ItemPlan.class, second, run, plan -> true, ItemPlan::new);
        assertNotSame(a, b);
        assertEquals(64, a.work + b.work);
        assertSame(a, work.visit(2, ItemPlan.class, first, run, plan -> true, ItemPlan::new));
        assertSame(b, work.visit(2, ItemPlan.class, second, run, plan -> true, ItemPlan::new));
        assertEquals(128, a.work + b.work);
    }

    @Test
    void ticketDetachesEvenWhenAnEarlierQueuedPlanThrows() {
        var work = new TickOutputWork();
        var run = UUID.randomUUID();
        class Bound extends ItemPlan implements TickOutputWork.TicketPlan {

            int detached;

            @Override
            public TickResult prepared() {
                return TickResult.pending();
            }

            @Override
            public void detach() {
                detached++;
            }
        }
        var failure = new IllegalStateException("queued work failed");
        var earlier = new ItemPlan() {

            @Override
            public int advance(int budget) {
                if (work > 0) {
                    throw failure;
                }
                return super.advance(budget);
            }
        };
        work.visit(1, ItemPlan.class, run, plan -> true, () -> earlier);
        var bound = new Bound();
        var type = resource("bound");
        assertEquals(TickResult.pending(), work.prepare(1, Bound.class, type, run, plan -> true, () -> bound));
        assertEquals(1, bound.detached);
        assertSame(
                failure,
                assertThrows(
                        IllegalStateException.class,
                        () -> work.prepare(2, Bound.class, type, run, plan -> true, Bound::new)));
        assertEquals(2, bound.detached);
        var replacement = work.visit(2, ItemPlan.class, run, plan -> true, ItemPlan::new);
        assertNotSame(earlier, replacement);
        assertEquals(0, bound.work);
        assertEquals(0, replacement.work);
        assertSame(replacement, work.visit(3, ItemPlan.class, run, plan -> true, ItemPlan::new));
        assertEquals(64, bound.work);
        assertEquals(0, replacement.work);
        assertSame(replacement, work.visit(4, ItemPlan.class, run, plan -> true, ItemPlan::new));
        assertEquals(64, replacement.work);
    }

    @Test
    void partialAdvanceFailureExhaustsTheTickBeforeReplacement() {
        var work = new TickOutputWork();
        var run = UUID.randomUUID();
        var type = resource("partial");
        var failure = new IllegalStateException("failed after consuming work");
        var failed = new ItemPlan() {

            int closes;

            @Override
            public int advance(int budget) {
                super.advance(40);
                throw failure;
            }

            @Override
            public void close() {
                closes++;
            }
        };
        assertSame(
                failure,
                assertThrows(
                        IllegalStateException.class,
                        () -> work.visit(1, ItemPlan.class, type, run, plan -> true, () -> failed)));
        assertEquals(40, failed.work);
        assertEquals(0, work.remainingWork());
        assertEquals(1, failed.closes);
        var replacement = work.visit(1, ItemPlan.class, type, run, plan -> true, ItemPlan::new);
        assertNotSame(failed, replacement);
        assertEquals(0, replacement.work);
        assertSame(replacement, work.visit(2, ItemPlan.class, type, run, plan -> true, ItemPlan::new));
        assertEquals(64, replacement.work);
        assertEquals(1, failed.closes);
    }

    @Test
    void competingBatchesReachDependentOutputsWithinOneOwnerBudget() {
        var work = new TickOutputWork();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var a = new ItemPlan();
        var b = new ItemPlan();
        var fluid = new FluidPlan();
        var chemical = new ChemicalPlan();
        for (int tick = 0; tick < 80; tick++) {
            int before = a.work + b.work + fluid.work + chemical.work;
            assertSame(a, work.visit(tick, ItemPlan.class, first, plan -> plan == a, () -> a));
            assertSame(b, work.visit(tick, ItemPlan.class, second, plan -> plan == b, () -> b));
            if (!a.pending()) {
                work.visit(tick, FluidPlan.class, first, plan -> true, () -> fluid);
                if (!fluid.pending()) {
                    work.visit(tick, ChemicalPlan.class, first, plan -> true, () -> chemical);
                }
            }
            assertTrue(a.work + b.work + fluid.work + chemical.work - before <= 64);
            if (tick == 2) {
                assertTrue(a.work > 0 && b.work > 0);
            }
        }
        for (var plan : List.of(a, b, fluid, chemical)) {
            assertEquals(RecipePlanner.Status.SELECTED, plan.state);
        }
    }

    @Test
    void replacementKeepsSpentBudgetAndRemovedRunsLoseTheirPlans() {
        var work = new TickOutputWork();
        var batch = UUID.randomUUID();
        var initial = work.visit(8, ItemPlan.class, batch, plan -> true, ItemPlan::new);
        assertEquals(64, initial.work);
        var replacement = work.visit(8, ItemPlan.class, batch, plan -> false, ItemPlan::new);
        assertNotSame(initial, replacement);
        assertEquals(0, replacement.work);
        assertSame(replacement, work.visit(9, ItemPlan.class, batch, plan -> true, ItemPlan::new));
        assertEquals(64, replacement.work);
        work.begin(10);
        work.retainPaidRuns(11, Stream::empty);
        var resumed = work.visit(11, ItemPlan.class, batch, plan -> true, ItemPlan::new);
        assertNotSame(replacement, resumed);
        assertEquals(64, resumed.work);
    }

    @Test
    void paidRunCompletesLargeOutputAcrossAlternatingTickPermission() {
        var work = new TickOutputWork();
        var run = UUID.randomUUID();
        var initial = work.visit(0, ItemPlan.class, run, unused -> true, ItemPlan::new);
        assertTrue(initial.pending());
        for (int tick = 1; tick <= 80 && initial.pending(); tick++) {
            work.retainPaidRuns(tick, () -> Stream.of(run));
            work.begin(tick);
            if (tick % 2 == 0) {
                assertSame(initial, work.visit(tick, ItemPlan.class, run, plan -> true, ItemPlan::new));
            }
        }
        assertEquals(RecipePlanner.Status.SELECTED, initial.state);
        work.retainPaidRuns(100, () -> Stream.of(run));
        var changed = work.visit(100, ItemPlan.class, run, plan -> false, ItemPlan::new);
        assertNotSame(initial, changed);
        assertEquals(64, changed.work);
    }
}
