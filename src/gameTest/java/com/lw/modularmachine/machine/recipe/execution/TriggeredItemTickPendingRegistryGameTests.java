package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;

@GameTestHolder("mmcece_real_triggered_item_tick_pending")
@PrefixGameTestTemplate(false)
public final class TriggeredItemTickPendingRegistryGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_tick_pending_triggered_items");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:triggered_item_tick_pending_registry");

    private TriggeredItemTickPendingRegistryGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void triggeredItemPendingOutputPlanningResumesThroughTheResourceRegistry(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_triggered_items","duration":10,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "triggered_resources":[{"resource":"item","io":"output","tick":1,"amount":1,
                       "item":{"id":"minecraft:iron_ingot"}}]}
                    """).getAsJsonObject(), helper.getLevel().registryAccess()));
            var run = FrozenRecipeFactory.prepare(
                    RECIPE,
                    recipe,
                    0,
                    helper.getLevel().registryAccess(),
                    ticket.hatches(),
                    helper.getLevel().getGameTime(),
                    UpgradeSnapshot.identity(0),
                    InputGroup.SHARED,
                    1,
                    Map.of(),
                    null).run();

            var first = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.resource() == RecipeResourceDefinitions.ITEM && first.prepared() == null,
                    "A due triggered item across 65 output slots must remain pending without a participant");
            helper.assertTrue(triggeredIron(owner) == 0, "Pending trigger output planning changed an item bus");
            resumeUntilReady(helper, owner, run, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Triggered item PENDING registry preparation: " + error);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void triggeredItemProbabilityKeepsTheOriginalDueRowIndexAcrossBudgetSlices(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_triggered_items","duration":10,"parallelized":true,"random_seed":918273,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "triggered_resources":[
                       {"resource":"item","io":"output","tick":2,"amount":1,"item":{"id":"minecraft:stone"}},
                       {"resource":"item","io":"output","tick":1,"amount":1,"chance":0,"item":{"id":"minecraft:iron_ingot"}},
                       {"resource":"item","io":"output","tick":1,"amount":1,"chance":0.5,"item":{"id":"minecraft:iron_ingot"}}]}
                    """).getAsJsonObject(), helper.getLevel().registryAccess()));
            var run = FrozenRecipeFactory.prepare(
                    RECIPE,
                    recipe,
                    ticket.definitionEpoch(),
                    helper.getLevel().registryAccess(),
                    ticket.hatches(),
                    helper.getLevel().getGameTime(),
                    UpgradeSnapshot.identity(0),
                    InputGroup.SHARED,
                    128,
                    Map.of(),
                    null).run();
            var original = new Random(918273 ^ 0x5AF1B012A357FC11L ^ (1L << 32) ^ 1);
            int expected = 0;
            for (int draw = 0; draw < 128; draw++) {
                if (original.nextDouble() < 0.5) {
                    expected++;
                }
            }
            helper.assertTrue(
                    expected > 0 && expected < 128,
                    "The trigger sample must distinguish the original due-row stream");
            var first = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            var repeat = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.prepared() == null && repeat.status() == RecipeResourceExecution.TickStatus.PENDING && repeat.prepared() == null && triggeredIron(owner) == 0,
                    "Trigger capture and 128 draws bypassed or reopened the first shared owner allowance");
            resumeProbability(helper, owner, run, expected, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Triggered item probability setup: " + error);
        }
    }

    private static void resumeProbability(GameTestHelper helper, MachineControllerBlockEntity owner, FrozenRecipeRun run, int expected, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var result = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                helper.assertTrue(
                        triggeredIron(owner) == 0 && run.progress() == 0 && owner.runningRecipe().isEmpty(),
                        "A partial trigger probability cursor wrote output or installed/advanced a paid run");
                if (result.status() == RecipeResourceExecution.TickStatus.PENDING) {
                    helper.assertTrue(
                            result.prepared() == null && visits < 15,
                            "The probability trigger exceeded the existing 16-slice continuation bound");
                    var repeat = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                    helper.assertTrue(
                            repeat.status() == RecipeResourceExecution.TickStatus.PENDING && repeat.prepared() == null,
                            "A repeated trigger probability visit reopened same-tick work");
                    resumeProbability(helper, owner, run, expected, visits + 1);
                    return;
                }
                helper.assertTrue(
                        result.status() == RecipeResourceExecution.TickStatus.READY && result.prepared() != null && result.prepared().current(),
                        "The completed trigger probability cursor did not bind its current physical witness");
                var payment = result.prepared();
                payment.acquire();
                payment.resolve(true);
                payment.publish();
                helper.assertTrue(
                        triggeredIron(owner) == expected,
                        "Trigger probability used a declaration/global/IO index instead of the original due-item index");
                boolean rejected = false;
                try {
                    payment.acquire();
                } catch (IllegalStateException stale) {
                    rejected = true;
                }
                helper.assertTrue(
                        rejected && triggeredIron(owner) == expected,
                        "A resolved trigger probability participant replayed");
                helper.runAfterDelay(4, () -> {
                    helper.assertTrue(triggeredIron(owner) == expected, "Trigger probability output replayed after four ticks");
                    helper.succeed();
                });
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Triggered item probability continuation: " + error);
            }
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void ordinaryControllerKeepsTriggeredItemTickAtomicWhilePlanning(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            helper.runAfterDelay(2, () -> {
                try {
                    var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
                    var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                            {"machine":"mmcece:test_tick_pending_triggered_items","duration":100,
                             "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                             "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                             "energy_per_tick":3,
                             "triggered_resources":[{"resource":"item","io":"output","tick":1,"amount":1,
                               "item":{"id":"minecraft:iron_ingot"}}]}
                            """).getAsJsonObject(), helper.getLevel().registryAccess()));
                    var run = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            ticket.definitionEpoch(),
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            helper.getLevel().getGameTime() - 1,
                            UpgradeSnapshot.identity(0));
                    var energy = energyInput(helper, owner);
                    helper.assertTrue(
                            energy.resources().energy().receiveEnergy(3, false) == 3,
                            "Could not seed the exact triggered-item per-tick FE requirement");
                    var saved = new CompoundTag();
                    saved.put("run", run.save());
                    owner.runState().load(saved, helper.getLevel().registryAccess());
                    helper.assertTrue(
                            owner.runningRecipe().orElseThrow().runId().equals(run.runId()),
                            "The ordinary controller rejected its frozen triggered-item paid run");
                    pollOrdinary(helper, owner, 0, run.runId());
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Ordinary triggered-item PENDING setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Ordinary triggered-item PENDING fixture failed: " + error);
        }
    }

    private static void pollOrdinary(GameTestHelper helper, MachineControllerBlockEntity owner, int observedPlanningTicks, UUID paidRunId) {
        var planningTicks = new int[] { observedPlanningTicks };
        helper.runAfterDelay(1, () -> {
            try {
                var run = owner.runningRecipe().orElseThrow();
                helper.assertTrue(
                        run.runId().equals(paidRunId) && run.progress() <= 1,
                        "The ordinary controller changed or advanced the triggered paid run more than once");
                long energy = energyInput(helper, owner).resources().energy().stored();
                long iron = triggeredIron(owner);
                if (run.progress() == 0) {
                    helper
                            .assertTrue(energy == 3 && iron == 0, "An uncommitted triggered-item tick changed FE or its output bus");
                    if (owner.recipeRunStatus() == RecipeRunStatus.RESOURCE_PLANNING) {
                        planningTicks[0]++;
                    }
                    helper.assertTrue(
                            planningTicks[0] < 80,
                            "Triggered item output planning exceeded the bounded ordinary-controller poll count");
                    pollOrdinary(helper, owner, planningTicks[0], paidRunId);
                    return;
                }

                helper.assertTrue(
                        planningTicks[0] >= 1,
                        "The ordinary coordinator did not expose triggered-item RESOURCE_PLANNING before commit");
                helper.assertTrue(energy == 0 && iron == 1, "The ordinary triggered-item/FE tick did not commit exactly once");
                helper.assertTrue(
                        run.progress() == 1 && run.lastProgressTick() <= helper.getLevel().getGameTime(),
                        "The ordinary triggered paid run did not advance by exactly one committed tick");
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Ordinary triggered-item coordinator failed: " + error);
            }
        });
    }

    private static void resumeUntilReady(GameTestHelper helper, MachineControllerBlockEntity owner, FrozenRecipeRun run, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var resumed = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                if (resumed.status() == RecipeResourceExecution.TickStatus.READY) {
                    helper.assertTrue(
                            resumed.resource() == null && resumed.prepared() != null && resumed.prepared().hasWork(),
                            "The triggered item adapter returned an incomplete READY result");
                    helper.assertTrue(triggeredIron(owner) == 0, "A resumed trigger wrote output before transaction resolution");
                    helper.assertTrue(resumed.prepared().current(), "The resumed item output did not bind to its current ticket");
                    resumed.prepared().acquire();
                    resumed.prepared().resolve(true);
                    resumed.prepared().publish();
                    helper.assertTrue(triggeredIron(owner) == 1, "The triggered item output did not commit exactly once");
                    helper.succeed();
                    return;
                }

                helper.assertTrue(
                        resumed.status() == RecipeResourceExecution.TickStatus.PENDING && resumed.resource() == RecipeResourceDefinitions.ITEM && resumed.prepared() == null,
                        "The triggered item adapter failed instead of retaining its pending output plan");
                helper.assertTrue(triggeredIron(owner) == 0, "A pending item continuation changed an output bus");
                if (visits >= 15) {
                    helper.fail("The triggered item adapter did not finish its retained plan within 16 owner slices");
                    return;
                }
                resumeUntilReady(helper, owner, run, visits + 1);
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Triggered item PENDING registry resume: " + error);
            }
        });
    }

    private static MachineControllerBlockEntity buildController(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 0),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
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
        var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        owner.bindMachine(MACHINE);
        for (int attempt = 0; attempt < 400 && !owner.canCommitProduction(); attempt++) {
            StructureService.advance(level, 1024, 128, 50_000_000L);
        }
        if (!owner.canCommitProduction()) {
            throw new IllegalStateException("The 65-bus triggered-item fixture did not become production-ready");
        }

        return owner;
    }

    private static long triggeredIron(MachineControllerBlockEntity owner) {
        return RecipeExecutionTicket.captureTickItems(owner).orElseThrow().hatches().stream()
                .filter(hatch -> hatch.kind() == HatchKind.ITEM_OUTPUT)
                .flatMap(hatch -> IntStream.range(0, hatch.itemSlotCount()).mapToObj(slot -> Map.entry(hatch, slot)))
                .filter(
                        entry -> entry.getKey().itemKey(entry.getValue()) != null && entry.getKey().itemKey(entry.getValue()).item() == Items.IRON_INGOT)
                .mapToLong(entry -> entry.getKey().itemAmount(entry.getValue())).sum();
    }

    private static MachineHatchBlockEntity energyInput(GameTestHelper helper, MachineControllerBlockEntity owner) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.getBlockPos().offset(0, 1, 1));
    }
}
