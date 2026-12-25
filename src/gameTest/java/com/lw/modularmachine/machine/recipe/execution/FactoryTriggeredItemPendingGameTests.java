package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunSetCodec;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Real factory parallel coordinator ticks over a resumable Triggered Item
 * tick-output plan.
 */
@GameTestHolder("mmcece_factory_triggered_item_pending")
@PrefixGameTestTemplate(false)
public final class FactoryTriggeredItemPendingGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_factory_triggered_item_pending");
    private static final ResourceLocation RECIPE = ResourceLocation
            .parse("mmcece:mmcece/test_factory_triggered_item_pending");
    private static final String THREAD = "triggered_item_pending";
    private static final long INITIAL_FE = 6;
    private static final int MAX_POLLS = 80;

    private FactoryTriggeredItemPendingGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void parallel_factory_tick_keeps_both_paid_runs_atomic_through_triggered_item_pending(GameTestHelper helper) {
        try {
            var factory = buildFactory(helper);
            helper.runAfterDelay(2, () -> {
                try {
                    var ticket = RecipeExecutionTicket.capture(factory).orElseThrow();
                    var recipe = MachineRecipeCompiler.compile(
                            RecipeTestDefinitions.decode(
                                    JsonParser
                                            .parseString(
                                                    """
                                                            {"machine":"mmcece:test_factory_triggered_item_pending","duration":100,
                                                             "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                                                             "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                                                             "energy_per_tick":3,
                                                             "triggered_resources":[{"resource":"item","io":"output","tick":1,"amount":1, "item":{"id":"minecraft:iron_ingot"}}]}
                                                            """)
                                            .getAsJsonObject(),
                                    helper.getLevel().registryAccess()));
                    var upgrades = new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1);
                    long freezeTick = helper.getLevel().getGameTime() - 1;
                    var first = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            0,
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            freezeTick,
                            upgrades,
                            InputGroup.SHARED,
                            1,
                            Map.of());
                    var second = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            0,
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            freezeTick,
                            upgrades,
                            InputGroup.SHARED,
                            1,
                            Map.of());
                    helper.assertTrue(
                            !first.runId().equals(second.runId()),
                            "Parallel paid runs must retain independent identities");
                    var energyInput = energyInput(helper, factory);
                    helper.assertTrue(
                            energyInput.resources().energy().receiveEnergy((int) INITIAL_FE, false) == INITIAL_FE,
                            "Could not seed the exact combined per-tick FE requirement");

                    factory.threadConfiguration().replaceThreads(
                            List.of(
                                    new FactoryThreadState(
                                            THREAD,
                                            MACHINE,
                                            RECIPE,
                                            true,
                                            0,
                                            2,
                                            0,
                                            FactoryThreadState.State.IDLE,
                                            FactoryThreadState.Reason.NONE,
                                            0,
                                            upgrades)));
                    var saved = new CompoundTag();
                    var entry = new CompoundTag();
                    entry.putString("thread", THREAD);
                    entry.put("set", FactoryRunSetCodec.write(FactoryRunSet.ofRuns(List.of(first, second))));
                    var runEntries = new ListTag();
                    runEntries.add(entry);
                    saved.put("runs", runEntries);
                    factory.runState().load(saved, helper.getLevel().registryAccess());
                    helper.assertTrue(
                            factory.runSet(THREAD).runs().size() == 2,
                            "The real factory run-state loader rejected one of the paid runs");
                    pollFactory(helper, factory, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Factory parallel triggered-item setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Factory parallel triggered-item fixture failed: " + error);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void single_factory_run_keeps_tick_atomic_through_triggered_item_pending(GameTestHelper helper) {
        try {
            var factory = buildFactory(helper);
            helper.runAfterDelay(2, () -> {
                try {
                    var ticket = RecipeExecutionTicket.capture(factory).orElseThrow();
                    var recipe = MachineRecipeCompiler.compile(
                            RecipeTestDefinitions.decode(
                                    JsonParser
                                            .parseString(
                                                    """
                                                            {"machine":"mmcece:test_factory_triggered_item_pending","duration":100,
                                                             "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                                                             "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                                                             "energy_per_tick":3,
                                                             "triggered_resources":[{"resource":"item","io":"output","tick":1,"amount":1, "item":{"id":"minecraft:iron_ingot"}}]}
                                                            """)
                                            .getAsJsonObject(),
                                    helper.getLevel().registryAccess()));
                    var upgrades = new UpgradeSnapshot(0, 1, 1, 1, 1, 1, 1, 1);
                    var run = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            ticket.definitionEpoch(),
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            helper.getLevel().getGameTime() - 1,
                            upgrades,
                            InputGroup.SHARED,
                            1,
                            Map.of());
                    var energyInput = energyInput(helper, factory);
                    helper.assertTrue(
                            energyInput.resources().energy().receiveEnergy(3, false) == 3,
                            "Could not seed the exact single-run per-tick FE requirement");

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
                                            upgrades)));
                    var saved = new CompoundTag();
                    var entry = new CompoundTag();
                    entry.putString("thread", THREAD);
                    entry.put("set", FactoryRunSetCodec.write(FactoryRunSet.ofRuns(List.of(run))));
                    var runEntries = new ListTag();
                    runEntries.add(entry);
                    saved.put("runs", runEntries);
                    factory.runState().load(saved, helper.getLevel().registryAccess());
                    helper.assertTrue(
                            factory.runSet(THREAD).runs().size() == 1,
                            "The real factory run-state loader rejected the single paid run");
                    pollFactorySingle(helper, factory, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Factory single Triggered Item PENDING setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Factory single Triggered Item PENDING fixture failed: " + error);
        }
    }

    private static void pollFactory(GameTestHelper helper, FactoryControllerBlockEntity factory, int observedPlanningTicks) {
        var planningTicks = new int[] { observedPlanningTicks };
        helper.runAfterDelay(1, () -> {
            try {
                var set = factory.runSet(THREAD);
                helper.assertTrue(set.runs().size() == 2, "Factory lost one paid parallel run before commit");
                var runs = set.runs();
                var first = runs.get(0);
                var second = runs.get(1);
                helper.assertTrue(!first.runId().equals(second.runId()), "Factory merged distinct paid run identities");
                int progress = first.progress();
                helper.assertTrue(
                        runs.stream().allMatch(run -> run.progress() == progress),
                        "Parallel runs advanced by different amounts");
                long energy = energyInput(helper, factory).resources().energy().stored();
                long iron = totalOutputIron(factory);
                var state = factory.threadConfiguration().scheduler().channel(THREAD);

                if (progress == 0) {
                    helper.assertTrue(
                            energy == INITIAL_FE && iron == 0,
                            "A non-committed parallel tick changed FE or triggered item output");
                    if (state.reason() == FactoryThreadState.Reason.RESOURCE_PLANNING) {
                        helper.assertTrue(
                                state.state() == FactoryThreadState.State.WAITING,
                                "RESOURCE_PLANNING must expose the factory as waiting");
                        planningTicks[0]++;
                    } else {
                        helper.assertTrue(
                                state.state() == FactoryThreadState.State.RUNNING && state.reason() == FactoryThreadState.Reason.NONE,
                                "An incomplete run reported neither pre-tick nor RESOURCE_PLANNING state: " + state.reason());
                    }
                    helper.assertTrue(
                            planningTicks[0] < MAX_POLLS,
                            "Triggered Item output planning exceeded the bounded fixture poll count");
                    pollFactory(helper, factory, planningTicks[0]);
                    return;
                }

                helper.assertTrue(progress == 1, "Exact FE funding should permit one and only one committed parallel tick");
                helper.assertTrue(planningTicks[0] >= 1, "The factory path did not expose RESOURCE_PLANNING before commit");
                helper.assertTrue(energy == 0, "Parallel FE was not debited once per paid run in the same commit");
                helper.assertTrue(
                        iron == 2,
                        "Both frozen triggered item outputs must be inserted exactly once in the parallel commit");
                helper.assertTrue(
                        runs.stream().allMatch(run -> run.progress() == 1 && !run.pendingOutput()),
                        "The parallel commit did not advance both runs together");
                helper.assertTrue(
                        state.reason() == FactoryThreadState.Reason.NONE || state.reason() == FactoryThreadState.Reason.WAITING_ENERGY,
                        "The completed resource tick left an invalid factory status: " + state.reason());
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Factory parallel triggered-item pending tick failed: " + error);
            }
        });
    }

    private static void pollFactorySingle(GameTestHelper helper, FactoryControllerBlockEntity factory, int observedPlanningTicks) {
        var planningTicks = new int[] { observedPlanningTicks };
        helper.runAfterDelay(1, () -> {
            try {
                var runs = factory.runSet(THREAD).runs();
                helper.assertTrue(runs.size() == 1, "Factory lost its single paid run before commit");
                var run = runs.getFirst();
                long energy = energyInput(helper, factory).resources().energy().stored();
                long iron = totalOutputIron(factory);
                var state = factory.threadConfiguration().scheduler().channel(THREAD);
                helper.assertTrue(
                        run.progress() <= 1,
                        "Factory single run advanced more than once during Triggered Item planning");
                if (run.progress() == 0) {
                    helper.assertTrue(
                            energy == 3 && iron == 0,
                            "An uncommitted factory single-run tick changed FE or Triggered Item output");
                    if (state.reason() == FactoryThreadState.Reason.RESOURCE_PLANNING) {
                        helper.assertTrue(
                                state.state() == FactoryThreadState.State.WAITING,
                                "RESOURCE_PLANNING must expose the factory single-run channel as waiting");
                        planningTicks[0]++;
                    }
                    helper.assertTrue(
                            planningTicks[0] < MAX_POLLS,
                            "Factory single-run Triggered Item output planning exceeded the bounded fixture poll count");
                    pollFactorySingle(helper, factory, planningTicks[0]);
                    return;
                }

                helper.assertTrue(
                        run.progress() == 1 && run.lastProgressTick() <= helper.getLevel().getGameTime(),
                        "The factory single run did not advance by exactly one committed tick: progress=" + run
                                .progress() + ", lastProgressTick=" +
                                run
                                        .lastProgressTick() +
                                ", gameTime=" + helper.getLevel().getGameTime());
                helper.assertTrue(
                        planningTicks[0] >= 1 && energy == 0 && iron == 1,
                        "The factory single-run Triggered Item/FE tick did not commit exactly once after RESOURCE_PLANNING");
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Factory single Triggered Item PENDING coordinator failed: " + error);
            }
        });
    }

    private static FactoryControllerBlockEntity buildFactory(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 0),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 0),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        for (int index = 0; index < 65; index++) {
            int x = index % 11 - 5;
            int z = index / 11 + 2;
            level.setBlockAndUpdate(
                    origin.offset(x, 0, z),
                    MachineRegistries.HATCHES.get("item_output_bus_tiny").get().defaultBlockState());
        }
        var factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
        factory.bindMachine(MACHINE);
        for (int attempt = 0; attempt < 400 && !factory.canCommitStructure(); attempt++) {
            StructureService.advance(level, 1024, 128, 50_000_000L);
        }
        helper.assertTrue(
                factory.canCommitStructure(),
                "The real factory with 65 typed Triggered Item output hatches did not confirm its structure");

        return factory;
    }

    private static MachineHatchBlockEntity energyInput(GameTestHelper helper, FactoryControllerBlockEntity factory) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(factory.getBlockPos().offset(0, 1, 1));
    }

    private static long totalOutputIron(FactoryControllerBlockEntity factory) {
        return RecipeExecutionTicket.captureTickItems(factory).orElseThrow().hatches().stream()
                .filter(hatch -> hatch.kind() == HatchKind.ITEM_OUTPUT)
                .flatMap(hatch -> IntStream.range(0, hatch.itemSlotCount()).mapToObj(slot -> Map.entry(hatch, slot)))
                .filter(
                        entry -> entry.getKey().itemKey(entry.getValue()) != null && entry.getKey().itemKey(entry.getValue()).item() == Items.IRON_INGOT)
                .mapToLong(entry -> entry.getKey().itemAmount(entry.getValue())).sum();
    }
}
