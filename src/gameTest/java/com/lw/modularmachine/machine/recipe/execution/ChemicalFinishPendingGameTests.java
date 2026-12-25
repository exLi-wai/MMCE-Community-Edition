package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunSetCodec;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Real finish coordinators under an isolated, restored 64-work output budget.
 */
@GameTestHolder("mmcece_chemical_finish_pending")
@PrefixGameTestTemplate(false)
public final class ChemicalFinishPendingGameTests {

    private static final String BATCH = "chemical_finish_pending";
    private static final String THREAD = "chemical_finish";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_chemical_finish_pending");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_chemical_finish_pending");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final int OUTPUT_WORK = 64;
    private static final int MAX_POLLS = 80;
    private static final int INITIAL_FE = 9;
    private static Integer savedOrdinaryWork;
    private static Integer savedFactoryWork;

    private ChemicalFinishPendingGameTests() {}

    @BeforeBatch(batch = BATCH)
    public static void setIsolatedOutputBudget(ServerLevel level) {
        savedOrdinaryWork = MachineConfig.RECIPE_OUTPUT_WORK.get();
        savedFactoryWork = MachineConfig.FACTORY_OUTPUT_WORK.get();
        MachineConfig.RECIPE_OUTPUT_WORK.set(OUTPUT_WORK);
        MachineConfig.FACTORY_OUTPUT_WORK.set(OUTPUT_WORK);
    }

    @AfterBatch(batch = BATCH)
    public static void restoreOutputBudget(ServerLevel level) {
        try {
            if (savedOrdinaryWork != null) {
                MachineConfig.RECIPE_OUTPUT_WORK.set(savedOrdinaryWork);
            }
        } finally {
            if (savedFactoryWork != null) {
                MachineConfig.FACTORY_OUTPUT_WORK.set(savedFactoryWork);
            }
            savedOrdinaryWork = savedFactoryWork = null;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 120)
    public static void ordinary_finish_keeps_all_outputs_and_paid_run_atomic_through_planning(GameTestHelper helper) {
        start(helper, false, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 120)
    public static void single_factory_finish_keeps_all_outputs_and_paid_run_atomic_through_planning(GameTestHelper helper) {
        start(helper, true, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 120)
    public static void parallel_factory_finish_keeps_all_outputs_and_paid_runs_atomic_through_planning(GameTestHelper helper) {
        start(helper, true, 2);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 120)
    public static void ordinary_parallel_finish_retains_completion_probability_across_budget_slices(GameTestHelper helper) {
        start(helper, false, 1, 128, 0.5);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 120)
    public static void factory_multirun_finish_retains_completion_probability_across_budget_slices(GameTestHelper helper) {
        start(helper, true, 2, 128, 0.5);
    }

    private static void start(GameTestHelper helper, boolean factory, int count) {
        start(helper, factory, count, 1, 1);
    }

    private static void start(GameTestHelper helper, boolean factory, int count, int instances, double chance) {
        try {
            helper.assertTrue(
                    ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                    "Chemical finish planning requires actual Mekanism hydrogen");
            helper.assertTrue(
                    MachineConfig.RECIPE_OUTPUT_WORK.get() == OUTPUT_WORK && MachineConfig.FACTORY_OUTPUT_WORK.get() == OUTPUT_WORK,
                    "The isolated finish fixture did not install its 64-work test budget");
            var fixture = build(helper, factory);
            helper.runAfterDelay(2, () -> {
                try {
                    var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                    var runs = new ArrayList<FrozenRecipeRun>();
                    for (int index = 0; index < count; index++) {
                        runs.add(completedRun(helper, ticket, instances, chance));
                    }
                    installRuns(helper, fixture, runs);
                    var expected = currentRuns(fixture).stream().map(FrozenRecipeRun::runId).toList();
                    helper.assertTrue(
                            expected.size() == count && expected.stream().distinct().count() == count,
                            "Loading completed paid runs changed or merged their identities");
                    var reference = new Random(918273 ^ 0x67E95C90FD643253L);
                    long sampled = chance == 1 ? instances : 0;
                    if (chance > 0 && chance < 1) {
                        for (int draw = 0; draw < instances; draw++) {
                            if (reference.nextDouble() < chance) {
                                sampled++;
                            }
                        }
                    }
                    var output = new ExpectedOutput(count, count * sampled);
                    assertResources(helper, fixture, ExpectedOutput.EMPTY);
                    poll(helper, fixture, expected, output, 0, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Chemical finish setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Chemical finish fixture failed: " + error);
        }
    }

    private static void poll(GameTestHelper helper, Fixture fixture, List<UUID> expected, ExpectedOutput output, int visits, int planningTicks) {
        helper.runAfterDelay(1, () -> {
            try {
                var current = currentRuns(fixture);
                if (current.isEmpty()) {
                    helper.assertTrue(planningTicks > 0, "The actual finish coordinator did not expose OUTPUT_PLANNING");
                    assertResources(helper, fixture, output);
                    verifyNoReplay(helper, fixture, output, 0);
                    return;
                }

                helper.assertTrue(
                        current.stream().map(FrozenRecipeRun::runId).toList().equals(expected),
                        "Finish planning replaced or partially removed paid run identities");
                helper.assertTrue(
                        current.stream().allMatch(run -> run.pendingOutput() && run.progress() == run.duration()),
                        "Finish planning changed a completed paid run's progress or state");
                assertResources(helper, fixture, ExpectedOutput.EMPTY);
                boolean planning;
                if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
                    var channel = controller.threadConfiguration().scheduler().channel(THREAD);
                    planning = channel.reason() == FactoryThreadState.Reason.OUTPUT_PLANNING;
                    helper.assertTrue(
                            !planning || channel.state() == FactoryThreadState.State.WAITING,
                            "The factory did not expose unfinished output planning as WAITING");
                } else {
                    planning = ((MachineControllerBlockEntity) fixture.owner())
                            .recipeRunStatus() == RecipeRunStatus.OUTPUT_PLANNING;
                }
                helper.assertTrue(visits < MAX_POLLS, "The bounded Chemical finish planning fixture did not complete");
                poll(helper, fixture, expected, output, visits + 1, planningTicks + (planning ? 1 : 0));
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Chemical finish coordinator failed: " + error);
            }
        });
    }

    private static void verifyNoReplay(GameTestHelper helper, Fixture fixture, ExpectedOutput expected, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                helper.assertTrue(currentRuns(fixture).isEmpty(), "The completed paid run reappeared after output commit");
                assertResources(helper, fixture, expected);
                if (visits < 3) {
                    verifyNoReplay(helper, fixture, expected, visits + 1);
                    return;
                }
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Chemical finish replay guard failed: " + error);
            }
        });
    }

    private static void assertResources(GameTestHelper helper, Fixture fixture, ExpectedOutput outputs) {
        helper.assertTrue(
                fixture.energy().resources().energy().stored() == INITIAL_FE,
                "Finish planning or commit charged the already-completed run's FE again");
        long items = 0;
        for (int slot = 0; slot < fixture.items().resources().inventory().getSlots(); slot++) {
            var stack = fixture.items().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(stack.isEmpty() || stack.is(Items.STONE), "Finish emitted an unexpected item identity");
            items += stack.getCount();
        }
        long chemicals = 0;
        for (var hatch : fixture.chemicals()) {
            var chemical = hatch.resources().chemicalTank().getStack();
            helper.assertTrue(
                    chemical.isEmpty() || chemical.chemical().equals(HYDROGEN),
                    "Finish emitted an unexpected Chemical identity");
            chemicals += chemical.amount();
        }
        helper.assertTrue(
                items == outputs.items() && chemicals == outputs.chemicals(),
                "Finish did not atomically install the exact item and Chemical totals: items=" + items + ", chemicals=" + chemicals);
    }

    private static List<FrozenRecipeRun> currentRuns(Fixture fixture) {
        if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
            return controller.runSet(THREAD).runs();
        }
        return ((MachineControllerBlockEntity) fixture.owner()).runningRecipe().stream().toList();
    }

    private static FrozenRecipeRun completedRun(GameTestHelper helper, RecipeExecutionTicket ticket, int instances, double chance) {
        var declaration = JsonParser
                .parseString(
                        """
                                {"machine":"mmcece:test_chemical_finish_pending","duration":1,"energy_per_tick":3,"parallelized":true,"random_seed":918273,
                                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                                 "chemicals":{"outputs":[{"chemical":"mekanism:hydrogen","amount":1}]}}
                                """)
                .getAsJsonObject();
        declaration.getAsJsonObject("chemicals").getAsJsonArray("outputs").get(0).getAsJsonObject()
                .addProperty("chance", chance);
        declaration.getAsJsonArray("outputs").get(0).getAsJsonObject().addProperty("parallel_unaffected", true);
        var recipe = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(declaration, helper.getLevel().registryAccess()));
        long tick = helper.getLevel().getGameTime();
        return FrozenRecipeFactory.freeze(
                RECIPE,
                recipe,
                ticket.definitionEpoch(),
                helper.getLevel().registryAccess(),
                ticket.hatches(),
                tick - 2,
                UpgradeSnapshot.identity(0),
                InputGroup.SHARED,
                instances,
                Map.of()).advanced(tick - 1).finished();
    }

    private static void installRuns(GameTestHelper helper, Fixture fixture, List<FrozenRecipeRun> runs) {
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
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 0),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 0),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        var chemicals = new ArrayList<MachineHatchBlockEntity>();
        for (int index = 0; index < 65; index++) {
            var position = origin.offset(index % 11 - 5, 0, index / 11 + 2);
            level.setBlockAndUpdate(
                    position,
                    MachineRegistries.HATCHES.get("chemical_output_hatch_normal").get().defaultBlockState());
            chemicals.add((MachineHatchBlockEntity) level.getBlockEntity(position));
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
        helper.assertTrue(ready(owner), "The Chemical finish machine did not confirm its 65 typed output hatches");
        var items = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 0));
        var energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
        helper.assertTrue(
                energy.resources().energy().receiveEnergy(INITIAL_FE, false) == INITIAL_FE,
                "Could not seed the unchanged finish-stage FE baseline");
        return new Fixture(owner, items, energy, List.copyOf(chemicals));
    }

    private static boolean ready(StructureService.StructureSubject owner) {
        return owner instanceof FactoryControllerBlockEntity controller ? controller
                .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
    }

    private record Fixture(
                           StructureService.StructureSubject owner,
                           MachineHatchBlockEntity items,
                           MachineHatchBlockEntity energy,
                           List<MachineHatchBlockEntity> chemicals) {}

    private record ExpectedOutput(int items, long chemicals) {

        private static final ExpectedOutput EMPTY = new ExpectedOutput(0, 0);
    }
}
