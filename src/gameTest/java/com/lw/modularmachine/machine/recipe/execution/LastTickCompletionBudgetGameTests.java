package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunSetCodec;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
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
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The last paid tick waits for its frozen completion draws before acquiring
 * fees.
 */
@GameTestHolder("mmcece_completion_budgeted")
@PrefixGameTestTemplate(false)
public final class LastTickCompletionBudgetGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_completion_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:test_completion_budgeted");
    private static final String THREAD = "completion";
    private static final int INSTANCES = 128;
    private static final long SEED = 918273;
    private static final int RESERVE_FE = 17;
    private static final int MAX_POLLS = 80;
    private static final int[][] OFFSETS = { { -1, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 0, -1, 1 }, { -1, 1, 1 }, { 1, -1, 1 } };
    private static final String[] HATCHES = { "item_input_bus_normal", "item_output_bus_normal", "fluid_input_hatch_normal",
            "fluid_output_hatch_normal", "energy_input_hatch_reinforced", "energy_output_hatch_normal" };

    private LastTickCompletionBudgetGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 160)
    public static void ordinary_last_paid_tick_waits_for_completion_draws_before_charging(GameTestHelper helper) {
        start(helper, false, 1, true);
    }

    @GameTest(template = "empty16", timeoutTicks = 160)
    public static void single_factory_last_paid_tick_waits_for_completion_draws_before_charging(GameTestHelper helper) {
        start(helper, true, 1, true);
    }

    @GameTest(template = "empty16", timeoutTicks = 160)
    public static void parallel_factory_last_paid_tick_waits_for_all_completion_draws(GameTestHelper helper) {
        start(helper, true, 2, true);
    }

    @GameTest(template = "empty16", timeoutTicks = 160)
    public static void free_factory_last_tick_waits_for_completion_draws_without_touching_fe(GameTestHelper helper) {
        start(helper, true, 2, false);
    }

    private static void start(GameTestHelper helper, boolean factory, int count, boolean paid) {
        try {
            var fixture = build(helper, factory);
            helper.runAfterDelay(2, () -> {
                try {
                    var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                    var recipe = declaration(helper, paid);
                    var runs = new ArrayList<FrozenRecipeRun>();
                    long tick = helper.getLevel().getGameTime() - 1;
                    for (int index = 0; index < count; index++) {
                        runs.add(
                                FrozenRecipeFactory.freeze(
                                        RECIPE,
                                        recipe,
                                        ticket.definitionEpoch(),
                                        helper.getLevel().registryAccess(),
                                        ticket.hatches(),
                                        tick,
                                        UpgradeSnapshot.identity(0),
                                        InputGroup.SHARED,
                                        INSTANCES,
                                        Map.of()));
                    }
                    int fee = paid ? 3 * INSTANCES * count : 0;
                    int initial = RESERVE_FE + fee;
                    helper.assertTrue(
                            fixture.energy().resources().energy().receiveEnergy(initial, false) == initial,
                            "The reinforced fixture input could not hold one exact final fee plus its reserve");
                    install(helper, fixture, runs);
                    var ids = currentRuns(fixture).stream().map(FrozenRecipeRun::runId).toList();
                    helper.assertTrue(
                            ids.size() == count && ids.stream().distinct().count() == count,
                            "The actual loader rejected or merged completed-tick test identities");
                    int itemSample = sample(SEED, 0.125);
                    int fluidSample = sample(SEED ^ 0x73BFE15FD01F13B7L, 0.5);
                    helper.assertTrue(
                            itemSample > 0 && itemSample * count <= 64 && fluidSample > 0 && fluidSample < INSTANCES,
                            "The independent samples must fit the unchanged output bus and distinguish full from sampled production");
                    assertResources(helper, fixture, initial, 0, 0);
                    poll(helper, fixture, ids, initial, count * itemSample, count * fluidSample, 0, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Last-tick completion setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Last-tick completion fixture failed: " + error);
        }
    }

    private static int sample(long seed, double chance) {
        var reference = new Random(seed);
        int amount = 0;
        for (int draw = 0; draw < INSTANCES; draw++) {
            if (reference.nextDouble() < chance) {
                amount++;
            }
        }
        return amount;
    }

    private static void poll(GameTestHelper helper, Fixture fixture, List<UUID> ids, int initial, int items, int fluid, int visits, int planningTicks) {
        helper.runAfterDelay(1, () -> {
            try {
                int observedPlanning = planningTicks;
                var runs = currentRuns(fixture);
                if (runs.isEmpty()) {
                    helper.assertTrue(observedPlanning > 0, "The actual last tick never exposed RESOURCE_PLANNING");
                    assertResources(helper, fixture, RESERVE_FE, items, fluid);
                    verifyNoReplay(helper, fixture, items, fluid, 0);
                    return;
                }
                helper.assertTrue(
                        runs.stream().map(FrozenRecipeRun::runId).toList().equals(ids),
                        "Completion sampling replaced or partially removed the paid run set");
                helper.assertTrue(
                        runs.stream().allMatch(
                                run -> run.progress() == runs.getFirst().progress() && run.pendingOutput() == runs.getFirst().pendingOutput()),
                        "A factory batch committed only a subset of the final paid ticks");
                if (!runs.getFirst().pendingOutput()) {
                    helper.assertTrue(
                            runs.stream().allMatch(run -> run.progress() == 0),
                            "A pending completion sampler advanced its run before the final transaction");
                    assertResources(helper, fixture, initial, 0, 0);
                    boolean planning;
                    if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
                        var channel = controller.threadConfiguration().scheduler().channel(THREAD);
                        planning = channel.reason() == FactoryThreadState.Reason.RESOURCE_PLANNING;
                        helper.assertTrue(
                                !planning || channel.state() == FactoryThreadState.State.WAITING,
                                "The factory did not expose completion sampling as WAITING");
                    } else {
                        planning = ((MachineControllerBlockEntity) fixture.owner())
                                .recipeRunStatus() == RecipeRunStatus.RESOURCE_PLANNING;
                    }
                    observedPlanning += planning ? 1 : 0;
                } else {
                    helper.assertTrue(
                            runs.stream().allMatch(run -> run.progress() == 1 && run.duration() == 1),
                            "Completion did not preserve its one-tick frozen duration");
                    helper
                            .assertTrue(observedPlanning > 0, "Final fees were charged without any budgeted completion continuation");
                    assertResources(helper, fixture, RESERVE_FE, 0, 0);
                }
                helper.assertTrue(visits < MAX_POLLS, "A bounded final-tick completion stream did not finish");
                poll(helper, fixture, ids, initial, items, fluid, visits + 1, observedPlanning);
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Last-tick completion continuation failed: " + error);
            }
        });
    }

    private static void verifyNoReplay(GameTestHelper helper, Fixture fixture, int items, int fluid, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                helper.assertTrue(
                        currentRuns(fixture).isEmpty(),
                        "The finished run reappeared without a registered startup recipe");
                assertResources(helper, fixture, RESERVE_FE, items, fluid);
                if (visits < 3) {
                    verifyNoReplay(helper, fixture, items, fluid, visits + 1);
                } else {
                    helper.succeed();
                }
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Last-tick completion replay guard failed: " + error);
            }
        });
    }

    private static void assertResources(GameTestHelper helper, Fixture fixture, int energy, int items, int fluid) {
        helper.assertTrue(
                fixture.energy().resources().energy().stored() == energy,
                "Completion planning or replay changed final-tick FE: " + fixture.energy().resources().energy().stored());
        int found = 0;
        for (int slot = 0; slot < fixture.items().resources().inventory().getSlots(); slot++) {
            var stack = fixture.items().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(stack.isEmpty() || stack.is(Items.STONE), "Completion emitted a different item identity");
            found += stack.getCount();
        }
        var stack = fixture.fluid().resources().fluidTank().getFluid();
        helper.assertTrue(
                stack.isEmpty() || stack.getFluid() == Fluids.WATER,
                "Completion emitted a different fluid identity");
        helper.assertTrue(
                found == items && stack.getAmount() == fluid,
                "Completion output differs from independent original streams: item=" + found + ", fluid=" + stack.getAmount());
    }

    private static MachineRecipe declaration(GameTestHelper helper, boolean paid) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_completion_budgeted","duration":1,"parallelized":true,"random_seed":918273,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1,"chance":0.125}],
                 "fluid_outputs":[{"id":"minecraft:water","amount":1,"chance":0.5}]}
                """).getAsJsonObject();
        json.addProperty("energy_per_tick", paid ? 3 : 0);
        return MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess()));
    }

    private static List<FrozenRecipeRun> currentRuns(Fixture fixture) {
        if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
            return controller.runSet(THREAD).runs();
        }
        return ((MachineControllerBlockEntity) fixture.owner()).runningRecipe().stream().toList();
    }

    private static void install(GameTestHelper helper, Fixture fixture, List<FrozenRecipeRun> runs) {
        var saved = new CompoundTag();
        if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
            var upgrades = new UpgradeSnapshot(0, runs.size(), 1, 1, 1, 1, 1, 1);
            controller.threadConfiguration().replaceThreads(
                    List.of(
                            new FactoryThreadState(
                                    THREAD,
                                    MACHINE,
                                    RECIPE,
                                    true,
                                    0,
                                    runs.size(),
                                    0,
                                    FactoryThreadState.State.IDLE,
                                    FactoryThreadState.Reason.NONE,
                                    0,
                                    upgrades)));
            var entry = new CompoundTag();
            entry.putString("thread", THREAD);
            entry.put("set", FactoryRunSetCodec.write(FactoryRunSet.ofRuns(runs)));
            var entries = new ListTag();
            entries.add(entry);
            saved.put("runs", entries);
            controller.runState().load(saved, helper.getLevel().registryAccess());
        } else {
            saved.put("run", runs.getFirst().save());
            ((MachineControllerBlockEntity) fixture.owner()).runState().load(saved, helper.getLevel().registryAccess());
        }
    }

    private static Fixture build(GameTestHelper helper, boolean factory) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                factory ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        var hatches = new ArrayList<MachineHatchBlockEntity>();
        for (int index = 0; index < HATCHES.length; index++) {
            var offset = OFFSETS[index];
            var position = origin.offset(offset[0], offset[1], offset[2]);
            level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(HATCHES[index]).get().defaultBlockState());
            hatches.add((MachineHatchBlockEntity) level.getBlockEntity(position));
        }
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity controller) {
            controller.bindMachine(MACHINE);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
        }
        for (int attempt = 0; attempt < 400 && !ready(owner); attempt++) {
            StructureService.advance(level, 1024, 128, 50_000_000L);
        }
        helper.assertTrue(ready(owner), "The final-tick fixture could not confirm its six typed ports");
        return new Fixture(owner, hatches.get(1), hatches.get(3), hatches.get(4));
    }

    private static boolean ready(StructureService.StructureSubject owner) {
        return owner instanceof FactoryControllerBlockEntity controller ? controller
                .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
    }

    private record Fixture(
                           StructureService.StructureSubject owner,
                           MachineHatchBlockEntity items,
                           MachineHatchBlockEntity fluid,
                           MachineHatchBlockEntity energy) {}
}
