package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.AtomicRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.restoreEnergy;

@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_fe_io_lifecycle")
@PrefixGameTestTemplate(false)
public final class FeInputOutputLifecycleGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:fe_dual_direction_tick");
    private static final String FACTORY_THREAD = "fe_shared";
    private static final ResourceLocation FACTORY_RECIPE = ResourceLocation.parse("mmcece_test:fe_factory_shared_tick");

    private FeInputOutputLifecycleGameTests() {}

    @SubscribeEvent
    public static void registerEnergyIoRecipe(RegisterMachineRecipesEvent event) {
        if (Arrays.stream(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).map(String::trim)
                .anyMatch("mmcece_fe_io_lifecycle"::equals)) {
            event.add(
                    MachineRecipeBuilder.create(RECIPE, MACHINE, 2).priority(200).parallelized(false).energyPerTick(100)
                            .energyOutputPerTick(80).itemInput(new ItemStack(Items.DIRT), 2)
                            .itemOutput(new ItemStack(Items.STONE), 1));
            event.add(
                    MachineRecipeBuilder.create(FACTORY_RECIPE, MACHINE, 5).priority(200).parallelized(true).energyPerTick(256)
                            .energyOutputPerTick(256).itemInput(new ItemStack(Items.DIRT), 1)
                            .itemOutput(new ItemStack(Items.IRON_INGOT), 1));
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 180)
    public static void positiveEnergyInputAndOutputArePaidIndependently(GameTestHelper helper) {
        runEnergyIoTick(helper, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 180)
    public static void blockedEnergyOutputDoesNotChargeInputOrAdvanceRun(GameTestHelper helper) {
        runEnergyIoTick(helper, true);
    }

    @GameTest(template = "empty16", timeoutTicks = 240)
    public static void parallelRunsShareInputAndOutputLimitsWithoutNetting(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> {
                    if (failure != null) {
                        helper.fail("FE multi-run recipe reload failed: " + failure);
                        return;
                    }
                    try {
                        var ticket = RecipeResourceRegressionGameTests.build(helper, true);
                        var factory = (FactoryControllerBlockEntity) ticket.owner();
                        var upgrades = new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1);
                        factory.threadConfiguration().replaceThreads(
                                List.of(
                                        new FactoryThreadState(
                                                FACTORY_THREAD,
                                                MACHINE,
                                                FACTORY_RECIPE,
                                                true,
                                                0,
                                                2,
                                                0,
                                                FactoryThreadState.State.IDLE,
                                                FactoryThreadState.Reason.NONE,
                                                0,
                                                upgrades)));

                        var origin = factory.getBlockPos();
                        var energyInput = hatch(helper, origin.offset(-1, 1, 1));
                        var energyOutput = hatch(helper, origin.offset(1, -1, 1));
                        helper.assertTrue(
                                energyInput.resources().energy().transferLimit() == 512 && energyOutput.resources().energy().transferLimit() == 512,
                                "The normal FE hatches must expose a shared 512 FE/t limit");
                        helper.assertTrue(
                                energyInput.resources().energy().receiveEnergy(511, false) == 511,
                                "Could not seed the input hatch");

                        var sequence = helper.startSequence();
                        sequence.thenWaitUntil(() -> {
                            factory.serverTick();
                            helper.assertTrue(
                                    factory.runSet(FACTORY_THREAD).runs().size() == 2,
                                    "The factory did not start both parallel runs");
                        });
                        sequence.thenWaitUntil(() -> {
                            factory.serverTick();
                            helper.assertTrue(
                                    factory.runSet(FACTORY_THREAD).runs().stream().allMatch(run -> run.progress() == 0) && energyInput.resources().energy().stored() == 511 && energyOutput.resources().energy().stored() == 0,
                                    "A 511/512 FE shortfall partially advanced runs or created output energy");
                        });
                        sequence.thenExecute(
                                () -> helper.assertTrue(
                                        energyInput.resources().energy().receiveEnergy(1, false) == 1,
                                        "Could not complete the exact shared input allowance"));
                        sequence.thenWaitUntil(() -> {
                            factory.serverTick();
                            helper.assertTrue(
                                    factory.runSet(FACTORY_THREAD).runs().size() == 2 && factory.runSet(FACTORY_THREAD).runs().stream().allMatch(run -> run.progress() == 1) && energyInput.resources().energy().stored() == 0 && energyOutput.resources().energy().stored() == 512,
                                    "Two 256 FE/t runs did not atomically extract 512 and independently insert 512");
                        });
                        sequence.thenSucceed();
                    } catch (RuntimeException | AssertionError error) {
                        helper.fail("Parallel FE resource commit: " + error);
                    }
                }));
    }

    private static void runEnergyIoTick(GameTestHelper helper, boolean blockOutput) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> {
                    if (failure != null) {
                        helper.fail("FE input/output recipe reload failed: " + failure);
                        return;
                    }
                    var ticket = RecipeResourceRegressionGameTests.build(helper, false);
                    var controller = (MachineControllerBlockEntity) ticket.owner();
                    readyFixture(helper, controller, ready -> {
                        try {
                            var origin = ready.getBlockPos();
                            var input = hatch(helper, origin.offset(-1, 1, 1));
                            var output = hatch(helper, origin.offset(1, -1, 1));
                            restoreEnergy(input, 100);
                            restoreEnergy(output, blockOutput ? output.resources().energy().capacity() : 0);
                            var catalog = MachineRecipeService.catalogFor(ready).orElseThrow();
                            var search = RecipeSearch.begin(ready, catalog, Set.of(RECIPE.toString())).orElseThrow();
                            var result = search.advance(10_000);
                            var candidateIds = catalog.recipes().candidates().stream().map(candidate -> candidate.id()).toList();
                            var snapshots = RecipeExecutionTicket.captureForSearch(ready).orElseThrow().hatches().stream()
                                    .map(
                                            hatch -> hatch.kind() + ":" + hatch.selector() + ":items=" + hatch.items().stream()
                                                    .map(stack -> stack.getItem() + "x" + stack.getCount()).toList())
                                    .toList();
                            helper.assertTrue(
                                    result.plan().isPresent() && result.plan().orElseThrow().recipe().id().equals(RECIPE.toString()),
                                    "FE recipe was not selected: status=" + result.status() + ", catalogMachine=" + catalog
                                            .machineId() + ", candidates=" + candidateIds + ", ports=" + snapshots);
                            var plan = result.plan().orElseThrow();
                            helper
                                    .assertTrue(plan.start() == AtomicRecipeStarter.Result.STARTED, "FE input/output run did not start");
                            var started = ready.runningRecipe().orElseThrow();
                            afterWorldTick(helper, started.lastProgressTick(), () -> {
                                try {
                                    ready.serverTick();
                                    if (blockOutput) {
                                        helper.assertTrue(
                                                ready.runningRecipe().orElseThrow().progress() == 0 && input.resources().energy().stored() == 100 && output.resources().energy().stored() == output.resources().energy().capacity(),
                                                "Blocked FE output charged input or advanced the paid run");
                                        helper.succeed();
                                        return;
                                    }
                                    helper.assertTrue(
                                            ready.runningRecipe().orElseThrow().progress() == 1 && input.resources().energy().stored() == 0 && output.resources().energy().stored() == 80,
                                            "Positive FE input/output were netted or did not commit independently");
                                    helper.succeed();
                                } catch (RuntimeException exception) {
                                    helper.fail("FE input/output tick failed: " + exception);
                                }
                            });
                        } catch (RuntimeException exception) {
                            helper.fail("FE input/output lifecycle failed: " + exception);
                        }
                    });
                }));
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, BlockPos position) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
    }

    private static void readyFixture(GameTestHelper helper, MachineControllerBlockEntity controller, Consumer<MachineControllerBlockEntity> next) {
        helper.runAfterDelay(2, () -> {
            for (int attempt = 0; attempt < 200 && !controller.canCommitProduction(); attempt++) {
                StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            }
            helper.assertTrue(controller.canCommitProduction(), "FE input/output structure failed to confirm");
            next.accept(controller);
        });
    }

    private static void afterWorldTick(GameTestHelper helper, long previousProgressTick, Runnable action) {
        helper.runAfterDelay(1, () -> {
            if (helper.getLevel().getGameTime() <= previousProgressTick) {
                afterWorldTick(helper, previousProgressTick, action);
            } else {
                action.run();
            }
        });
    }
}
