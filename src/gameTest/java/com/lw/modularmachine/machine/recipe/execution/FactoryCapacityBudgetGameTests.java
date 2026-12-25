package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Actual factory search retains its unpaid plan across capacity work slices.
 */
@GameTestHolder("mmcece_parallel_capacity_budget")
@PrefixGameTestTemplate(false)
public final class FactoryCapacityBudgetGameTests {

    private static final String BATCH = "factory_capacity_budget";
    private static final String THREAD = "capacity_budget";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_parallel_capacity_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation
            .parse("mmcece:mmcece/test_parallel_capacity_budgeted");
    private static final int SEARCH_WORK = 16;
    private static Integer savedSearchWork;

    private FactoryCapacityBudgetGameTests() {}

    private record Fixture(
                           FactoryControllerBlockEntity factory,
                           MachineHatchBlockEntity input,
                           MachineHatchBlockEntity output,
                           List<ItemStack> outputImage,
                           long inputRevision,
                           long outputRevision) {}

    @BeforeBatch(batch = BATCH)
    public static void useIsolatedSearchBudget(ServerLevel level) {
        savedSearchWork = MachineConfig.FACTORY_SEARCH_WORK.get();
        MachineConfig.FACTORY_SEARCH_WORK.set(SEARCH_WORK);
    }

    @AfterBatch(batch = BATCH)
    public static void restoreSearchBudget(ServerLevel level) {
        if (savedSearchWork != null) {
            MachineConfig.FACTORY_SEARCH_WORK.set(savedSearchWork);
            savedSearchWork = null;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 240)
    public static void actual_factory_search_yields_then_pays_once_after_capacity_admission(GameTestHelper helper) {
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
                MachineRegistries.HATCHES.get("item_output_bus_ludicrous").get().defaultBlockState());
        for (var offset : List
                .of(new BlockPos(0, 1, 1), new BlockPos(0, 2, 1), new BlockPos(1, 1, 1), new BlockPos(-1, 1, 1))) {
            level.setBlockAndUpdate(
                    origin.offset(offset),
                    MachineRegistries.HATCHES.get("fluid_input_hatch_normal").get().defaultBlockState());
        }
        var factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
        factory.bindMachine(MACHINE);
        helper.runAfterDelay(2, () -> {
            for (int visit = 0; visit < 200 && !factory.canCommitStructure(); visit++) {
                StructureService.advance(level, 512, 64, 50_000_000L);
            }
            helper.assertTrue(factory.canCommitStructure(), "Factory capacity structure did not settle");
            helper.assertTrue(
                    MachineRecipeService.catalogFor(factory).orElseThrow().definition(RECIPE.toString()) != null,
                    "Factory capacity recipe was not published in the real catalog");
            var input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            var output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            helper.assertTrue(
                    output.resources().inventory().getSlots() > SEARCH_WORK,
                    "Output capture must exceed one unchanged factory search work slice");
            var outputs = new ArrayList<ItemStack>();
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = slot == output.resources().inventory().getSlots() - 1 ? ItemStack.EMPTY : new ItemStack(
                        Items.STONE,
                        64);
                output.resources().inventory().setStackInSlot(slot, stack);
                outputs.add(stack.copy());
            }
            factory.threadConfiguration().replaceThreads(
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
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            var fixture = new Fixture(
                    factory,
                    input,
                    output,
                    List.copyOf(outputs),
                    input.resources().resourceRevision(),
                    output.resources().resourceRevision());
            pollSearch(helper, fixture, 0, 0);
        });
    }

    private static void pollSearch(GameTestHelper helper, Fixture fixture, int visits, int budgetWaits) {
        helper.runAfterDelay(1, () -> {
            helper.assertTrue(
                    MachineConfig.FACTORY_SEARCH_WORK.get() == SEARCH_WORK,
                    "Factory capacity continuation changed its original work budget");
            var runs = fixture.factory().runSet(THREAD).runs();
            assertOutputUnchanged(helper, fixture);
            if (runs.isEmpty()) {
                helper.assertTrue(
                        fixture.input().resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && fixture.input().resources().inventory().getStackInSlot(0).getCount() == 1 && fixture.input().resources().resourceRevision() == fixture.inputRevision(),
                        "Unpaid factory capacity preparation changed its input");
                var state = fixture.factory().scheduler().requireChannel(THREAD);
                helper.assertTrue(
                        state.reason() == FactoryThreadState.Reason.SEARCH_BUDGET,
                        "Factory waiting for bounded search reported another reason: " + state.reason());
                helper.assertTrue(visits < 180, "Factory capacity continuation did not finish within its real tick bound");
                pollSearch(helper, fixture, visits + 1, budgetWaits + 1);
                return;
            }
            helper.assertTrue(
                    budgetWaits > 0 && runs.size() == 1 && runs.getFirst().recipeId().equals(RECIPE),
                    "Factory failed to retain one real budget wait before starting its selected recipe");
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).isEmpty(),
                    "Factory startup failed to pay its one real input");
            UUID runId = runs.getFirst().runId();
            helper.runAfterDelay(4, () -> {
                var resumed = fixture.factory().runSet(THREAD).runs();
                helper.assertTrue(
                        resumed.size() == 1 && resumed.getFirst().runId().equals(runId) && fixture.input().resources().inventory().getStackInSlot(0).isEmpty(),
                        "Factory recreated its paid run or debited the input again after admission");
                assertOutputUnchanged(helper, fixture);
                helper.succeed();
            });
        });
    }

    private static void assertOutputUnchanged(GameTestHelper helper, Fixture fixture) {
        helper.assertTrue(
                fixture.output().resources().resourceRevision() == fixture.outputRevision(),
                "Factory capacity preparation changed its output resource revision");
        for (int slot = 0; slot < fixture.outputImage().size(); slot++) {
            helper.assertTrue(
                    ItemStack
                            .matches(fixture.outputImage().get(slot), fixture.output().resources().inventory().getStackInSlot(slot)),
                    "Factory capacity preparation changed a captured physical output slot");
        }
    }
}
