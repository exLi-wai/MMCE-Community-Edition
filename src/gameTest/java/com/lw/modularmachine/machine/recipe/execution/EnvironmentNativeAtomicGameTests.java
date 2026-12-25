package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import hellfirepvp.astralsorcery.common.config.server.GeneralConfig;
import hellfirepvp.astralsorcery.common.constellation.level.LevelSkyHandler;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Actual time conditions gate the same start/tick transactions as Item, Fluid
 * and FE.
 */
@GameTestHolder("mmcece_environment_native_atomic")
@PrefixGameTestTemplate(false)
public final class EnvironmentNativeAtomicGameTests {

    private static final String BATCH = "environment_native_atomic";
    private static final String THREAD = "environment_native";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_environment_native_atomic");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_environment_native_atomic");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:environment_native_atomic");
    private static final String CONSTELLATION_BATCH = "constellation_native_atomic";
    private static final ResourceLocation CONSTELLATION = ResourceLocation.parse("astralsorcery:discidia");
    private static Scenario active;

    private EnvironmentNativeAtomicGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void restoreTimeAndObserver(ServerLevel level) {
        if (active != null) {
            level.setDayTime(active.savedTime);
            if (active.constellation) {
                active.tickSky();
            }
            active = null;
        }
        RecipeLifecycleEvents.remove(OBSERVER);
    }

    @AfterBatch(batch = CONSTELLATION_BATCH)
    public static void restoreSkyAndObserver(ServerLevel level) {
        restoreTimeAndObserver(level);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void actual_time_changes_gate_both_owner_starts_and_paid_ticks_without_partial_native_commit(GameTestHelper helper) {
        verify(helper, false);
    }

    @GameTest(template = "empty16", batch = CONSTELLATION_BATCH, timeoutTicks = 400)
    public static void actual_moon_phase_changes_gate_both_owner_starts_and_paid_ticks_without_partial_native_commit(GameTestHelper helper) {
        helper.assertTrue(Mods.ASTRAL_SORCERY.isLoaded(), "Run with real Astral Sorcery native sky state");
        verify(helper, true);
    }

    private static void verify(GameTestHelper helper, boolean constellation) {
        helper.assertTrue(active == null, "Run this clock-changing namespace in isolation");
        active = new Scenario(helper, constellation);
        var scenario = active;
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::rejectStaleAndStart)
                .thenExecuteAfter(8, scenario::paused).thenExecute(() -> scenario.condition(true))
                .thenWaitUntil(scenario::pending).thenExecuteAfter(8, scenario::blocked).thenExecute(scenario::releaseOutput)
                .thenWaitUntil(scenario::finished).thenExecuteAfter(8, scenario::finished).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final long savedTime;
        private final boolean constellation;
        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private long activeTime = -1;
        private long inactiveTime = -1;
        private final List<Owner> owners = new ArrayList<>();

        private Scenario(GameTestHelper helper, boolean constellation) {
            this.helper = helper;
            this.constellation = constellation;
            machine = constellation ? ResourceLocation.parse("mmcece:test_constellation_native_atomic") : MACHINE;
            recipe = constellation ? ResourceLocation.parse("mmcece:mmcece/test_constellation_native_atomic") : RECIPE;
            savedTime = helper.getLevel().getDayTime();
            if (constellation) {
                long dayLength = GeneralConfig.CONFIG.dayLength.get();
                for (int day = 0; day < 8; day++) {
                    long time = day * dayLength + dayLength / 2;
                    helper.getLevel().setDayTime(time);
                    tickSky();
                    if (StarlightComponent.active(helper.getLevel(), CONSTELLATION)) {
                        activeTime = time;
                    } else {
                        inactiveTime = time;
                    }
                }
                helper.assertTrue(
                        activeTime >= 0 && inactiveTime >= 0,
                        "The registered native Discidia must have active and inactive moon phases");
            }
            condition(true);
            owners.add(new Owner(helper, false, new BlockPos(4, 5, 7), machine, recipe, constellation));
            owners.add(new Owner(helper, true, new BlockPos(11, 5, 7), machine, recipe, constellation));
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    context -> {
                        for (var owner : owners) {
                            if (context.controllerPosition().equals(owner.position) && context.machine().equals(machine)) {
                                switch (context.type()) {
                                    case STARTED -> owner.starts += context.after().size();
                                    case TICK -> owner.ticks += context.after().size();
                                    case FINISHED -> owner.finishes += context.before().size();
                                    default -> throw new IllegalStateException("Unexpected subscribed event");
                                }
                            }
                        }
                    });
        }

        private void tickSky() {
            LevelSkyHandler.getContext(helper.getLevel()).orElseThrow().getConstellationHandler().tick(helper.getLevel());
        }

        private void condition(boolean valid) {
            long time = valid ? 1000 : 13000;
            if (constellation) {
                time = valid ? activeTime : inactiveTime;
            }
            helper.getLevel().setDayTime(time);
            if (constellation) {
                tickSky();
                helper.assertTrue(
                        StarlightComponent.active(helper.getLevel(), CONSTELLATION) == valid,
                        "Use the real Astral Sorcery moon-phase state rather than replacing an active list");
            }
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            for (var owner : owners) {
                boolean current = owner.controller instanceof FactoryControllerBlockEntity factory ? factory
                        .canCommitStructure() : ((MachineControllerBlockEntity) owner.controller).canCommitProduction();
                helper.assertTrue(
                        current && MachineRecipeService.catalogFor(owner.controller)
                                .filter(catalog -> catalog.definition(recipe.toString()) != null).isPresent(),
                        "Wait across real ticks for the actual time-condition machine and recipe proofs");
            }
        }

        private void rejectStaleAndStart() {
            var plans = new ArrayList<RecipeStartPlan>();
            var searches = new ArrayList<RecipeSearch>();
            try {
                for (var owner : owners) {
                    owner.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
                    setFluid(owner.fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
                    helper.assertValueEqual(
                            owner.energy.resources().energy().receiveEnergy(12, false),
                            12,
                            "Seed precisely3paid FE ticks");
                    var search = owner.search();
                    searches.add(search);
                    plans.add(selected(search));
                }
                condition(false);
                for (int index = 0; index < owners.size(); index++) {
                    var owner = owners.get(index);
                    helper
                            .assertTrue(!owner.start(plans.get(index)), "A now-false actual time condition must reject the old plan");
                    helper.assertTrue(
                            owner.run() == null && owner.input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && owner.input.resources().inventory().getStackInSlot(0).getCount() == 1 && owner.fluidInput.resources().fluidTank().getFluidAmount() == 5 && owner.energy.resources().energy().stored() == 12 && owner.starts == 0 && owner.ticks == 0 && owner.finishes == 0,
                            "A false condition partially paid native resources, installed a run, or emitted production events");
                }
            } finally {
                searches.forEach(RecipeSearch::close);
            }
            condition(true);
            for (var owner : owners) {
                try (var search = owner.search()) {
                    helper.assertTrue(owner.start(selected(search)), "A new actual search under restored daylight must start");
                }
                helper.assertTrue(
                        owner.run() != null && owner.run().progress() == 0 && owner.input.resources().inventory().getStackInSlot(0).isEmpty() && owner.fluidInput.resources().fluidTank().getFluidAmount() == 0 && owner.energy.resources().energy().stored() == 12 && owner.starts == 1,
                        "Each actual start pays native startup resources exactly once");
                owner.frozen = owner.run().save();
                for (int slot = 0; slot < owner.output.resources().inventory().getSlots(); slot++) {
                    owner.output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                }
            }
            condition(false);
        }

        private RecipeStartPlan selected(RecipeSearch search) {
            for (int visit = 0; visit < 128; visit++) {
                var result = search.advance(65_536);
                helper.assertTrue(
                        result.status() != RecipePlanner.Status.NO_MATCH,
                        "The valid published condition recipe must match");
                if (result.plan().isPresent()) {
                    var plan = result.plan().orElseThrow();
                    helper.assertTrue(plan.recipe().id().equals(recipe.toString()), "Select this exact native recipe");
                    return plan;
                }
            }
            throw new IllegalStateException("Time-condition search exceeded its finite work visits");
        }

        private void paused() {
            for (var owner : owners) {
                helper.assertTrue(
                        owner.run() != null && owner.run().save().equals(owner.frozen) && owner.energy.resources().energy().stored() == 12 && owner.fluidOutput.resources().fluidTank().getFluidAmount() == 0 && owner.starts == 1 && owner.ticks == 0 && owner.finishes == 0,
                        "Eight actual night ticks must retain the full run, all FE and all production events");
            }
        }

        private void pending() {
            for (var owner : owners) {
                helper.assertTrue(
                        owner.run() != null && owner.run().pendingOutput() && owner.run().progress() == 3,
                        "Restored daylight must resume the same paid run to its blocked output boundary");
                owner.frozen = owner.run().save();
            }
            blocked();
        }

        private void blocked() {
            for (var owner : owners) {
                helper.assertTrue(
                        owner.run() != null && owner.run().save().equals(owner.frozen) && owner.energy.resources().energy().stored() == 0 && owner.fluidOutput.resources().fluidTank().getFluidAmount() == 0 && owner.starts == 1 && owner.ticks == 3 && owner.finishes == 0,
                        "Blocked native output must retain the same paid run without partial Fluid output or repeated FE");
            }
        }

        private void releaseOutput() {
            for (var owner : owners) {
                for (int slot = 0; slot < owner.output.resources().inventory().getSlots(); slot++) {
                    owner.output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
        }

        private void finished() {
            for (var owner : owners) {
                helper.assertTrue(
                        owner.run() == null && owner.starts == 1 && owner.ticks == 3 && owner.finishes == 1 && owner.energy.resources().energy().stored() == 0 && owner.input.resources().inventory().getStackInSlot(0).isEmpty() && owner.fluidInput.resources().fluidTank().getFluidAmount() == 0 && FluidStack
                                .matches(owner.fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && owner.output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && owner.output.resources().inventory().getStackInSlot(0).getCount() == 1,
                        "Full native outputs and finish must commit exactly once, including8actual ticks without replay");
                for (int slot = 1; slot < owner.output.resources().inventory().getSlots(); slot++) {
                    helper.assertTrue(
                            owner.output.resources().inventory().getStackInSlot(slot).isEmpty(),
                            "No additional output slot may contain a replay");
                }
            }
        }
    }

    private static final class Owner {

        private final StructureService.StructureSubject controller;
        private final BlockPos position;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private int starts;
        private int ticks;
        private int finishes;
        private CompoundTag frozen;

        private Owner(GameTestHelper helper, boolean factory, BlockPos relative, ResourceLocation machine, ResourceLocation recipe, boolean constellation) {
            var level = helper.getLevel();
            position = helper.absolutePos(relative);
            level.setBlockAndUpdate(
                    position,
                    factory ? FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            MachineControllerBlock.withOrientation(
                                    MachineRegistries.CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            input = hatch(level, position.offset(-1, 0, 1), "item_input_bus_normal");
            output = hatch(level, position.offset(1, 0, 1), "item_output_bus_normal");
            fluidInput = hatch(level, position.offset(0, 1, 1), "fluid_input_hatch_normal");
            fluidOutput = hatch(level, position.offset(0, -1, 1), "fluid_output_hatch_normal");
            energy = hatch(level, position.offset(-1, 1, 1), "energy_input_hatch_normal");
            level.setBlockAndUpdate(
                    position.offset(2, 1, 1),
                    (constellation ? MachineRegistries.CONSTELLATION.get() : MachineRegistries.ENVIRONMENT_HATCH.get())
                            .defaultBlockState());
            controller = (StructureService.StructureSubject) level.getBlockEntity(position);
            if (controller instanceof FactoryControllerBlockEntity factoryController) {
                factoryController.bindMachine(machine);
                factoryController.threadConfiguration().replaceThreads(
                        List.of(
                                new FactoryThreadState(
                                        THREAD,
                                        machine,
                                        recipe,
                                        true,
                                        0,
                                        1,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        UpgradeSnapshot.identity(0))));
            } else {
                ((MachineControllerBlockEntity) controller).bindMachine(machine);
            }
        }

        private RecipeSearch search() {
            return controller instanceof FactoryControllerBlockEntity factory ? RecipeSearch.beginFactory(factory, THREAD)
                    .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) controller).orElseThrow();
        }

        private boolean start(RecipeStartPlan plan) {
            return controller instanceof FactoryControllerBlockEntity factory ? FactoryRecipeStarter
                    .start(factory, THREAD, plan, 65_536) == FactoryRecipeStarter.Result.STARTED : AtomicRecipeStarter
                            .start(plan, 65_536).committed();
        }

        private FrozenRecipeRun run() {
            return controller instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) controller).runningRecipe().orElse(null);
        }
    }

    private static MachineHatchBlockEntity hatch(ServerLevel level, BlockPos position, String name) {
        level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(name).get().defaultBlockState());
        return (MachineHatchBlockEntity) level.getBlockEntity(position);
    }
}
