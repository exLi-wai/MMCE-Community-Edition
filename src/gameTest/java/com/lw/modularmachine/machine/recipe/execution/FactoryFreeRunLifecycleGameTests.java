package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipeRunState;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * A real no-tick-cost factory run retains the pre-commit snapshot in every TICK
 * event.
 */
@GameTestHolder("mmcece_factory_free_lifecycle")
@PrefixGameTestTemplate(false)
public final class FactoryFreeRunLifecycleGameTests {

    private static final String BATCH = "factory_free_lifecycle";
    private static final String THREAD = "free_lifecycle";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_factory_free_lifecycle");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_factory_free_lifecycle");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:factory_free_lifecycle");

    private FactoryFreeRunLifecycleGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void removeObserver(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void freeFactoryRunPublishesThreeDistinctCommittedTickTransitions(GameTestHelper helper) {
        var scenario = new Scenario(helper);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::searchAndStart)
                .thenWaitUntil(scenario::finished).thenExecuteAfter(8, scenario::finished).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final FactoryControllerBlockEntity controller;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private String invalid;

        private Scenario(GameTestHelper helper) {
            this.helper = helper;
            var level = helper.getLevel();
            var origin = helper.absolutePos(new BlockPos(7, 5, 7));
            level.setBlockAndUpdate(
                    origin,
                    FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY));
            level.setBlockAndUpdate(
                    origin.offset(-1, 0, 1),
                    MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
            level.setBlockAndUpdate(
                    origin.offset(1, 0, 1),
                    MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
            controller = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
            input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            controller.bindMachine(MACHINE);
            controller.threadConfiguration().replaceThreads(
                    List.of(
                            new FactoryThreadState(
                                    THREAD,
                                    MACHINE,
                                    RECIPE,
                                    true,
                                    0,
                                    1,
                                    0,
                                    FactoryThreadState.State.IDLE,
                                    FactoryThreadState.Reason.NONE,
                                    0,
                                    UpgradeSnapshot.identity(0))));
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    context -> {
                        if (!context.controllerPosition().equals(origin) || !context.machine().equals(MACHINE)) {
                            return;
                        }
                        // Listener exceptions are isolated by the publisher, so record any
                        // invalid observation and fail from the test's own sequence instead.
                        if (!context.factory() || !context.threadId().orElse("").equals(THREAD)) {
                            invalid = "The event lost its actual factory thread identity";
                        }
                        switch (context.type()) {
                            case STARTED -> {
                                starts += context.after().size();
                                runId = context.after().getFirst().runId();
                            }
                            case TICK -> {
                                if (context.before().size() != 1 || context.after().size() != 1) {
                                    invalid = "The single free run did not publish one paired transition";
                                    return;
                                }
                                var before = context.before().getFirst();
                                var after = context.after().getFirst();
                                if (before == after || !before.runId().equals(runId) || !after.runId().equals(runId) || before.state() != RecipeRunState.RUNNING || before.progress() != ticks || after.progress() != before.progress() + 1 || before.lastProgressTick() >= context.tick() || after.lastProgressTick() != context.tick() || after.duration() != 3 || after
                                        .state() != (after.progress() == 3 ? RecipeRunState.OUTPUT_PENDING : RecipeRunState.RUNNING)) {
                                    invalid = "Free-run event must retain distinct exact before/after values: tick=" + context
                                            .tick() + ", before=" + before + ", after=" + after + ", priorTicks=" + ticks;
                                }
                                ticks++;
                            }
                            case FINISHED -> finishes += context.before().size();
                            default -> throw new IllegalStateException("Unexpected subscribed event");
                        }
                    });
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            helper.assertTrue(
                    controller.canCommitStructure() && MachineRecipeService.catalogFor(controller)
                            .filter(catalog -> catalog.definition(RECIPE.toString()) != null).isPresent(),
                    "Wait across real ticks for the actual factory structure and published recipe catalog");
        }

        private void searchAndStart() {
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
            try (var search = RecipeSearch.beginFactory(controller, THREAD).orElseThrow()) {
                RecipeStartPlan plan = null;
                for (int visit = 0; visit < 128 && plan == null; visit++) {
                    var selected = search.advance(65_536);
                    helper.assertTrue(
                            selected.status() != RecipePlanner.Status.NO_MATCH,
                            "The actual no-tick-cost native recipe must match its one input");
                    plan = selected.plan().orElse(null);
                }
                helper.assertTrue(
                        plan != null && plan.recipe().id().equals(RECIPE.toString()),
                        "Select the exact actual three-tick factory recipe");
                var result = FactoryRecipeStarter.Result.BUSY;
                for (int visit = 0; visit < 128 && (result == FactoryRecipeStarter.Result.BUSY || result == FactoryRecipeStarter.Result.CHECK_PENDING); visit++) {
                    result = FactoryRecipeStarter.start(controller, THREAD, plan, 65_536);
                }
                helper.assertValueEqual(
                        result,
                        FactoryRecipeStarter.Result.STARTED,
                        "Pay and install through the real factory starter");
            }
            var run = controller.run(THREAD).orElseThrow();
            helper.assertTrue(
                    run.runId().equals(runId) && run.progress() == 0 && run.duration() == 3 && run.energyPerTick() == 0 && run.energyOutputPerTick() == 0 && run.fluidPerTick(helper.getLevel().registryAccess()).isEmpty() && input.resources().inventory().getStackInSlot(0).isEmpty() && starts == 1 && ticks == 0 && finishes == 0,
                    "Begin exactly one genuinely free-ticking paid run without an early tick or output");
        }

        private void finished() {
            helper.assertTrue(invalid == null, "Invalid actual free-run event observation: " + invalid);
            helper.assertTrue(
                    controller.run(THREAD).isEmpty() && starts == 1 && ticks == 3 && finishes == 1,
                    "The real ticker must publish STARTED once, TICK three times and FINISHED once; started=" + starts + ", ticks=" + ticks + ", finished=" + finishes + ", run=" + controller
                            .run(THREAD));
            helper.assertTrue(
                    input.resources().inventory().getStackInSlot(0).isEmpty() && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "Exactly one startup item must become one actual output, including eight real ticks without replay");
        }
    }
}
