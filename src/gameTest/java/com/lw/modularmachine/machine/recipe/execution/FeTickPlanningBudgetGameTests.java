package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.restoreEnergy;

@GameTestHolder("mmcece_fe_io_lifecycle")
@PrefixGameTestTemplate(false)
public final class FeTickPlanningBudgetGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:fe_dual_direction_tick");

    private FeTickPlanningBudgetGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 180)
    public static void exhaustedOwnerBudgetDefersFeWithoutChargingOrProgress(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var controller = (MachineControllerBlockEntity) ticket.owner();
        var catalog = MachineRecipeService.catalogFor(controller).orElseThrow();
        var search = RecipeSearch.begin(controller, catalog, Set.of(RECIPE.toString())).orElseThrow();
        var selected = search.advance(10_000).plan().orElseThrow();
        helper.assertTrue(selected.start() == AtomicRecipeStarter.Result.STARTED, "FE recipe did not start");

        var run = controller.runningRecipe().orElseThrow();
        var origin = controller.getBlockPos();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(origin.offset(-1, 1, 1));
        var output = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(origin.offset(1, -1, 1));
        restoreEnergy(input, 100);

        var work = TickOutputWork.forOwner(controller);
        var padding = work.visit(
                helper.getLevel().getGameTime(),
                Padding.class,
                run.runId(),
                previous -> previous.pending(),
                Padding::new);
        helper.assertTrue(!padding.pending() && work.remainingWork() == 0, "Fixture did not consume the owner work slice");

        var deferred = EnergyTickPlanning.prepare(controller, run, List.of(run));
        helper.assertTrue(deferred.pending(), "FE planning did not yield after the shared budget was exhausted");
        helper.assertTrue(
                controller.runningRecipe().orElse(null) == run && run.progress() == 0 && input.resources().energy().stored() == 100 && output.resources().energy().stored() == 0,
                "Pending FE planning changed the paid run or either energy direction");

        awaitCommit(helper, controller, run, input, output, helper.getLevel().getGameTime() + 5);
    }

    private static void awaitCommit(GameTestHelper helper, MachineControllerBlockEntity controller, FrozenRecipeRun run, MachineHatchBlockEntity input, MachineHatchBlockEntity output, long deadline) {
        helper.runAfterDelay(1, () -> {
            try {
                controller.serverTick();
                var current = controller.runningRecipe().orElse(null);
                if (current != null && current.runId().equals(run.runId()) && current.progress() == 1 && input.resources().energy().stored() == 0 && output.resources().energy().stored() == 80) {
                    helper.succeed();
                    return;
                }
                if (helper.getLevel().getGameTime() < deadline && current != null && current.runId().equals(run.runId()) && current.progress() == 0 && input.resources().energy().stored() == 100 && output.resources().energy().stored() == 0) {
                    awaitCommit(helper, controller, run, input, output, deadline);
                    return;
                }
                helper.fail(
                        "The FE plan did not resume and commit exactly once: progress=" + (current == null ? "missing" : current
                                .progress()) + ", sameRun=" + (current != null && current.runId().equals(run.runId())) + ", input=" + input.resources().energy()
                                        .stored() +
                                ", output=" + output.resources().energy().stored() + ", status=" + controller
                                        .recipeRunStatus() +
                                ", now=" + helper.getLevel()
                                        .getGameTime() +
                                ", started=" + run.lastProgressTick());
            } catch (RuntimeException | AssertionError failure) {
                helper.fail("Budgeted FE tick planning failed: " + failure);
            }
        });
    }

    private static final class Padding implements TickOutputWork.Plan {

        private int remaining = 64;

        @Override
        public int advance(int budget) {
            int used = Math.min(remaining, budget);
            remaining -= used;
            return used;
        }

        @Override
        public boolean pending() {
            return remaining > 0;
        }
    }
}
