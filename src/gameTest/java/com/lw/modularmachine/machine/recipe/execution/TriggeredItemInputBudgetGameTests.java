package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunSetCodec;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Real parallel trigger inputs preserve exact capacity through a broad
 * item-only row.
 */
@GameTestHolder("mmcece_triggered_item_input_budgeted")
@PrefixGameTestTemplate(false)
public final class TriggeredItemInputBudgetGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_triggered_item_input_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation
            .parse("mmcece:mmcece/test_triggered_item_input_budgeted");
    private static final String THREAD = "triggered_inputs";
    private static final String EXACT_NAME = "reserved trigger input";
    private static final int MAX_POLLS = 300;

    private TriggeredItemInputBudgetGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void probabilistic_trigger_input_preserves_full_proof_and_rechecks_same_tick_shortage(GameTestHelper helper) {
        try {
            var fixture = build(helper);
            var ticket = RecipeExecutionTicket.captureTickItems(fixture.factory()).orElseThrow();
            var slots = new ArrayList<PhysicalSlot>();
            for (var hatch : ticket.hatches()) {
                if (hatch.kind() == HatchKind.ITEM_INPUT) {
                    for (int slot = 0; slot < hatch.itemSlotCount(); slot++) {
                        slots.add(new PhysicalSlot(hatch.identity(), slot));
                    }
                }
            }
            helper.assertTrue(slots.size() >= 2, "The trigger sample fixture lacks two distinct physical input slots");
            var selected = List.of(slots.get(slots.size() - 2), slots.getLast());
            var recipe = MachineRecipeCompiler.compile(
                    RecipeTestDefinitions.decode(
                            JsonParser
                                    .parseString(
                                            """
                                                    {"machine":"mmcece:test_triggered_item_input_budgeted","duration":100,"parallelized":true,"random_seed":918273,
                                                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                                                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                                                     "triggered_resources":[{"resource":"item","io":"input","tick":1,"amount":1,"chance":0.5,
                                                       "item":{"id":"minecraft:iron_ingot"}}]}
                                                    """)
                                    .getAsJsonObject(),
                            helper.getLevel().registryAccess()));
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
            var original = new Random(918273 ^ 0x5AF1B012A357FC11L ^ (1L << 32));
            int expected = 0;
            for (int draw = 0; draw < 128; draw++) {
                if (original.nextDouble() < 0.5) {
                    expected++;
                }
            }
            helper
                    .assertTrue(expected > 0 && expected < 128, "The trigger input sample must be smaller than its full demand");
            fundSampleInput(selected, expected);
            var first = RecipeResourceExecutionRegistry.prepareTick(fixture.factory(), List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.prepared() == null,
                    "Trigger full input capture and probability draws bypassed the original owner allowance");
            resumeSampleInput(helper, fixture, selected, run, expected, false, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Trigger full/sample input setup: " + error);
        }
    }

    private static void fundSampleInput(List<PhysicalSlot> slots, int amount) {
        slots.getFirst().hatch().resources().inventory().setStackInSlot(
                slots.getFirst().slot(),
                amount == 0 ? ItemStack.EMPTY : new ItemStack(Items.IRON_INGOT, Math.min(64, amount)));
        slots.getLast().hatch().resources().inventory().setStackInSlot(
                slots.getLast().slot(),
                amount <= 64 ? ItemStack.EMPTY : new ItemStack(Items.IRON_INGOT, amount - 64));
    }

    private static int sampleInputTotal(List<PhysicalSlot> slots) {
        return slots.stream().mapToInt(slot -> slot.hatch().resources().inventory().getStackInSlot(slot.slot()).getCount())
                .sum();
    }

    private static void resumeSampleInput(GameTestHelper helper, Fixture fixture, List<PhysicalSlot> slots, FrozenRecipeRun run, int sampled, boolean replenished, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var result = RecipeResourceExecutionRegistry.prepareTick(fixture.factory(), List.of(run));
                helper.assertTrue(
                        sampleInputTotal(slots) == (replenished ? 128 : sampled) && run.progress() == 0 && fixture.factory().runSet(THREAD).runs().isEmpty(),
                        "A pending trigger input wrote inventory or installed/advanced a paid run");
                if (result.status() == RecipeResourceExecution.TickStatus.PENDING) {
                    helper.assertTrue(
                            result.prepared() == null && visits < MAX_POLLS,
                            "The trigger probability input exceeded the original continuation bound");
                    var repeat = RecipeResourceExecutionRegistry.prepareTick(fixture.factory(), List.of(run));
                    helper.assertTrue(
                            repeat.status() == RecipeResourceExecution.TickStatus.PENDING && repeat.prepared() == null,
                            "A repeated probability trigger input visit reopened same-tick work");
                    resumeSampleInput(helper, fixture, slots, run, sampled, replenished, visits + 1);
                    return;
                }
                if (!replenished) {
                    helper.assertTrue(
                            result.status() == RecipeResourceExecution.TickStatus.INSUFFICIENT && result.prepared() == null,
                            "Funding only the sampled trigger quantity incorrectly proved its complete demand");
                    helper.assertTrue(
                            RecipeResourceExecutionRegistry
                                    .stillUnavailable(fixture.factory(), List.of(run), RecipeResourceDefinitions.ITEM),
                            "FailurePolicy lost the unchanged same-tick completed trigger shortage");
                    fundSampleInput(slots, 128);
                    helper.assertTrue(
                            !RecipeResourceExecutionRegistry
                                    .stillUnavailable(fixture.factory(), List.of(run), RecipeResourceDefinitions.ITEM),
                            "A replenished trigger retained the old shortage authorization");
                    resumeSampleInput(helper, fixture, slots, run, sampled, true, visits + 1);
                    return;
                }
                helper.assertTrue(
                        result.status() == RecipeResourceExecution.TickStatus.READY && result.prepared() != null && result.prepared().current(),
                        "The funded trigger probability input did not bind its fresh full witness");
                var payment = result.prepared();
                payment.acquire();
                payment.resolve(true);
                payment.publish();
                helper.assertTrue(
                        sampleInputTotal(slots) == 128 - sampled,
                        "Trigger input did not debit exactly the independent original Random sample");
                boolean rejected = false;
                try {
                    payment.acquire();
                } catch (IllegalStateException stale) {
                    rejected = true;
                }
                helper.assertTrue(
                        rejected && sampleInputTotal(slots) == 128 - sampled,
                        "The resolved trigger input participant charged twice");
                helper.runAfterDelay(4, () -> {
                    helper.assertTrue(sampleInputTotal(slots) == 128 - sampled, "Trigger input replayed after four ticks");
                    helper.succeed();
                });
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Trigger full/sample input continuation: " + error);
            }
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void parallel_triggered_inputs_preserve_exact_capacity_and_wait_without_partial_payment(GameTestHelper helper) {
        try {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> {
                try {
                    var inputSlots = new ArrayList<PhysicalSlot>();
                    var captured = RecipeExecutionTicket.captureTickItems(fixture.factory()).orElseThrow();
                    for (var hatch : captured.hatches()) {
                        if (hatch.kind() == HatchKind.ITEM_INPUT) {
                            for (int slot = 0; slot < hatch.itemSlotCount(); slot++) {
                                inputSlots.add(new PhysicalSlot(hatch.identity(), slot));
                            }
                        }
                    }
                    helper.assertTrue(
                            inputSlots.size() >= 65,
                            "The actual ticket did not expose at least 65 physical trigger input slots");
                    var namedSlot = inputSlots.get(inputSlots.size() - 2);
                    var plainSlot = inputSlots.getLast();
                    helper.assertTrue(
                            namedSlot.hatch() != plainSlot.hatch() || namedSlot.slot() != plainSlot.slot(),
                            "The fixture selected the same physical slot twice");
                    namedSlot.hatch().resources().inventory().setStackInSlot(namedSlot.slot(), namedIron(2));
                    plainSlot.hatch().resources().inventory().setStackInSlot(plainSlot.slot(), new ItemStack(Items.IRON_INGOT, 1));
                    helper.assertTrue(
                            fixture.energy().resources().energy().receiveEnergy(6, false) == 6,
                            "Could not fund precisely one combined paid tick");
                    var ticket = RecipeExecutionTicket.capture(fixture.factory()).orElseThrow();
                    var recipe = recipe(helper);
                    var triggers = recipe.triggeredResources().rows();
                    helper.assertTrue(
                            triggers.size() == 3 && triggers.getFirst().match().equals("item") && triggers.get(1).match().equals("exact") && ItemStack.isSameItemSameComponents(triggers.get(1).item().orElseThrow(), namedIron(1)),
                            "The trigger fixture did not retain broad-before-exact declarations and the exact name component");
                    var upgrades = new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1);
                    long tick = helper.getLevel().getGameTime() - 1;
                    var first = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            ticket.definitionEpoch(),
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            tick,
                            upgrades,
                            InputGroup.SHARED,
                            1,
                            Map.of());
                    var second = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            ticket.definitionEpoch(),
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            tick,
                            upgrades,
                            InputGroup.SHARED,
                            1,
                            Map.of());
                    install(helper, fixture.factory(), first, second, upgrades);
                    var ids = fixture.factory().runSet(THREAD).runs().stream().map(FrozenRecipeRun::runId).toList();
                    helper.assertTrue(
                            ids.size() == 2 && !ids.getFirst().equals(ids.getLast()),
                            "The real factory loader rejected or merged the independent paid runs");
                    assertResources(helper, fixture, 2, 1, 0, 6);
                    poll(helper, fixture, plainSlot, ids, false, 0, 0, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Triggered Item input setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Triggered Item input fixture failed: " + error);
        }
    }

    private static void poll(GameTestHelper helper, Fixture fixture, PhysicalSlot plainSlot, List<UUID> ids, boolean replenished, int visits, int pendingBefore, int pendingAfter) {
        helper.runAfterDelay(1, () -> {
            try {
                var runs = fixture.factory().runSet(THREAD).runs();
                helper.assertTrue(
                        runs.size() == 2 && runs.stream().map(FrozenRecipeRun::runId).toList().equals(ids),
                        "Trigger planning changed, merged, or lost a paid run identity");
                int progress = runs.getFirst().progress();
                helper.assertTrue(
                        progress <= 1 && runs.stream().allMatch(run -> run.progress() == progress && !run.pendingOutput()),
                        "Triggered inputs partially advanced the paid batch or advanced it more than once");
                if (progress == 1) {
                    helper.assertTrue(
                            replenished && pendingBefore > 0 && pendingAfter > 0,
                            "The coordinator did not expose input planning both before shortage and after replenishment");
                    helper.assertTrue(
                            runs.getFirst().lastProgressTick() == runs.getLast().lastProgressTick(),
                            "The two paid runs did not commit their trigger progress in the same world tick");
                    assertResources(helper, fixture, 0, 0, 2, 0);
                    verifyNoReplay(helper, fixture, ids, 0);
                    return;
                }

                assertResources(helper, fixture, 2, replenished ? 2 : 1, 0, 6);
                var channel = fixture.factory().threadConfiguration().scheduler().channel(THREAD);
                boolean planning = channel.reason() == FactoryThreadState.Reason.RESOURCE_PLANNING;
                if (planning) {
                    helper.assertTrue(
                            channel.state() == FactoryThreadState.State.WAITING,
                            "Input RESOURCE_PLANNING did not expose a WAITING channel");
                }
                int before = pendingBefore + (!replenished && planning ? 1 : 0);
                int after = pendingAfter + (replenished && planning ? 1 : 0);
                boolean supplied = replenished;
                if (!replenished && channel.reason() == FactoryThreadState.Reason.WAITING_RESOURCE) {
                    helper.assertTrue(
                            before > 0 && channel.state() == FactoryThreadState.State.WAITING,
                            "The actual input shortage bypassed bounded preparation or did not wait");
                    var current = plainSlot.hatch().resources().inventory().getStackInSlot(plainSlot.slot());
                    helper.assertTrue(
                            ItemStack.isSameItemSameComponents(current, new ItemStack(Items.IRON_INGOT)) && current.getCount() == 1,
                            "Planning consumed or changed the ordinary iron before replenishment");
                    plainSlot.hatch().resources().inventory().setStackInSlot(plainSlot.slot(), new ItemStack(Items.IRON_INGOT, 2));
                    assertResources(helper, fixture, 2, 2, 0, 6);
                    supplied = true;
                }
                helper.assertTrue(
                        visits < MAX_POLLS,
                        "The bounded shared trigger input proof did not finish after replenishment");
                poll(helper, fixture, plainSlot, ids, supplied, visits + 1, before, after);
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Parallel Triggered Item input planning failed: " + error);
            }
        });
    }

    private static void verifyNoReplay(GameTestHelper helper, Fixture fixture, List<UUID> ids, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var runs = fixture.factory().runSet(THREAD).runs();
                helper.assertTrue(
                        runs.size() == 2 && runs.stream().map(FrozenRecipeRun::runId).toList().equals(ids) && runs.stream().allMatch(run -> run.progress() == 1 && !run.pendingOutput()),
                        "A committed trigger tick replayed or replaced a frozen paid run");
                assertResources(helper, fixture, 0, 0, 2, 0);
                if (visits < 3) {
                    verifyNoReplay(helper, fixture, ids, visits + 1);
                    return;
                }
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Triggered Item input replay guard failed: " + error);
            }
        });
    }

    private static void assertResources(GameTestHelper helper, Fixture fixture, int expectedNamed, int expectedPlain, int expectedGold, long expectedEnergy) {
        helper.assertTrue(
                fixture.energy().resources().energy().stored() == expectedEnergy,
                "Trigger input planning or commit changed the exact FE balance");
        int named = 0;
        int plain = 0;
        for (var hatch : fixture.inputs()) {
            for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                var stack = hatch.resources().inventory().getStackInSlot(slot);
                if (stack.isEmpty()) {
                    continue;
                }
                if (ItemStack.isSameItemSameComponents(stack, namedIron(1))) {
                    named += stack.getCount();
                } else {
                    helper.assertTrue(
                            ItemStack.isSameItemSameComponents(stack, new ItemStack(Items.IRON_INGOT)),
                            "Trigger input custody contains an unexpected item or component");
                    plain += stack.getCount();
                }
            }
        }
        helper.assertTrue(
                named == expectedNamed && plain == expectedPlain,
                "Named/exact and ordinary trigger inputs were consumed partially, reused, or charged more than once");
        int gold = 0;
        for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
            var stack = fixture.output().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    stack.isEmpty() || ItemStack.isSameItemSameComponents(stack, new ItemStack(Items.GOLD_INGOT)),
                    "An incomplete paid run emitted its final item or changed the trigger output components");
            gold += stack.getCount();
        }
        helper.assertTrue(gold == expectedGold, "The trigger gold output was emitted early or replayed");
    }

    private static ItemStack namedIron(int amount) {
        var stack = new ItemStack(Items.IRON_INGOT, amount);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(EXACT_NAME));
        return stack;
    }

    private static MachineRecipe recipe(GameTestHelper helper) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_triggered_item_input_budgeted","duration":100,"parallelized":true,
                 "failure_action":"still","energy_per_tick":3,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                 "triggered_resources":[
                   {"resource":"item","io":"input","tick":1,"amount":1,"match":"item",
                     "item":{"id":"minecraft:iron_ingot"}},
                   {"resource":"item","io":"input","tick":1,"amount":1,
                     "item":{"id":"minecraft:iron_ingot"}},
                   {"resource":"item","io":"output","tick":1,"amount":1,
                     "item":{"id":"minecraft:gold_ingot"}}]}
                """).getAsJsonObject();
        json.getAsJsonArray("triggered_resources").get(1).getAsJsonObject().add(
                "item",
                ItemStack.SINGLE_ITEM_CODEC
                        .encodeStart(helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE), namedIron(1))
                        .getOrThrow());
        return MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess()));
    }

    private static void install(GameTestHelper helper, FactoryControllerBlockEntity factory, FrozenRecipeRun first, FrozenRecipeRun second, UpgradeSnapshot upgrades) {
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
        var entry = new CompoundTag();
        entry.putString("thread", THREAD);
        entry.put("set", FactoryRunSetCodec.write(FactoryRunSet.ofRuns(List.of(first, second))));
        var entries = new ListTag();
        entries.add(entry);
        var saved = new CompoundTag();
        saved.put("runs", entries);
        factory.runState().load(saved, helper.getLevel().registryAccess());
    }

    private static Fixture build(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(1, 0, 0),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        var inputs = new ArrayList<MachineHatchBlockEntity>();
        for (int index = 0; index < 65; index++) {
            var position = origin.offset(index % 11 - 5, 0, index / 11 + 2);
            level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get("item_input_bus_tiny").get().defaultBlockState());
            inputs.add((MachineHatchBlockEntity) level.getBlockEntity(position));
        }
        var factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
        factory.bindMachine(MACHINE);
        for (int attempt = 0; attempt < 800 && !factory.canCommitStructure(); attempt++) {
            StructureService.advance(level, 4096, 256, 50_000_000L);
        }
        helper.assertTrue(factory.canCommitStructure(), "The 65-bus trigger input factory did not confirm its structure");
        var output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 0));
        var energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
        return new Fixture(factory, List.copyOf(inputs), output, energy);
    }

    private record PhysicalSlot(ResourceHatchHost hatch, int slot) {}

    private record Fixture(
                           FactoryControllerBlockEntity factory,
                           List<MachineHatchBlockEntity> inputs,
                           MachineHatchBlockEntity output,
                           MachineHatchBlockEntity energy) {}
}
