package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.AtomicRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.RecipeRunEngine;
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
import net.minecraft.server.level.TicketType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class RecipeEnergyLifecycleGameTests {

    private static final ResourceLocation MACHINE = id("test_recipe_energy_lifecycle");
    private static BlockPos failureActionOrigin;
    private static final TicketType<ChunkPos> FAILURE_FIXTURE_TICKET = TicketType
            .create("mmcece_failure_fixture", Comparator.comparingLong(ChunkPos::toLong));
    private static final Set<ChunkPos> failureFixtureChunks = new HashSet<>();

    private RecipeEnergyLifecycleGameTests() {}

    @GameTest(template = "empty16", batch = "recipe_energy_lifecycle", timeoutTicks = 600)
    public static void fe_per_tick_is_atomic_waits_and_splits_across_input_hatches(GameTestHelper helper) {
        reloadFixture(helper, RecipeEnergyLifecycleGameTests::build, controller -> {
            try {
                var energyA = hatch(helper, "energy_a");
                var energyB = hatch(helper, "energy_b");
                energyA.resources().energy().receiveEnergy(10, false);
                start(helper, controller, Items.DIRT);
                afterWorldTick(helper, controller.runningRecipe().orElseThrow().lastProgressTick(), () -> {
                    try {
                        controller.serverTick();
                        controller.serverTick();
                        helper.assertTrue(
                                controller.runningRecipe().orElseThrow().progress() == 1 && energyA.resources().energy().stored() == 5,
                                "Same-tick run calls advanced or charged the FE fee more than once: progress=" + controller
                                        .runningRecipe().map(run -> run.progress()).orElse(-1) + ", energy=" +
                                        energyA.resources().energy()
                                                .stored() +
                                        ", status=" + controller.recipeRunStatus());
                        helper.runAfterDelay(1, () -> {
                            try {
                                controller.serverTick();
                                controller.serverTick();
                                helper.assertTrue(
                                        controller.runningRecipe().isEmpty() && count(hatch(helper, "item_out"), Items.IRON_INGOT) == 1 && energyA.resources().energy().stored() == 0,
                                        "Paid FE run did not charge each progress tick and output exactly once");
                                readyFixture(helper, build(helper), next -> insufficientEnergyWaits(helper, next));
                            } catch (RuntimeException failure) {
                                helper.fail("FE run completion failed: " + failure);
                            }
                        });
                    } catch (RuntimeException failure) {
                        helper.fail("FE per-tick charge failed: " + failure);
                    }
                });
            } catch (RuntimeException failure) {
                helper.fail("FE recipe fixture failed: " + failure);
            }
        });
    }

    @GameTest(template = "empty16", batch = "recipe_failure_policy_lifecycle", timeoutTicks = 600)
    public static void reset_and_decrease_actions_apply_on_resource_shortage_and_preserve_fees(GameTestHelper helper) {
        reloadFixture(helper, RecipeEnergyLifecycleGameTests::buildFailureActionFixture, reset -> {
            try {
                var resetEngine = new RecipeRunEngine();
                var resetEnergy = RecipeResourceTicketGameTests.hatch(helper, reset, "energy_a");
                resetEnergy.resources().energy().receiveEnergy(5, false);
                start(helper, reset, Items.DIRT);
                afterWorldTick(helper, helper.getLevel().getGameTime(), () -> {
                    try {
                        var status = resetEngine.tick(reset, helper.getLevel());
                        helper.assertTrue(
                                reset.runningRecipe().orElseThrow().progress() == 1 && resetEnergy.resources().energy().stored() == 0,
                                "Reset fixture did not pay and advance once: status=" + status + ", energy=" + resetEnergy.resources()
                                        .energy().stored() + ", tick=" +
                                        helper.getLevel()
                                                .getGameTime() +
                                        ", last=" + reset.runningRecipe().orElseThrow().lastProgressTick());
                        afterWorldTick(helper, helper.getLevel().getGameTime(), () -> {
                            try {
                                resetEngine.tick(reset, helper.getLevel());
                                var resetRun = reset.runningRecipe().orElseThrow();
                                helper.assertTrue(
                                        resetRun.progress() == 0 && resetEnergy.resources().energy().stored() == 0 && resetEngine.status() == RecipeRunStatus.WAITING_ENERGY,
                                        "reset did not clear progress: progress=" + resetRun.progress() + ", energy=" + resetEnergy
                                                .resources().energy().stored() + ", status=" + resetEngine.status());
                                startDecreaseFailureAction(helper);
                            } catch (RuntimeException failure) {
                                helper.fail("Reset failure-action validation failed: " + failure);
                            }
                        });
                    } catch (RuntimeException failure) {
                        helper.fail("Reset failure-action validation failed: " + failure);
                    }
                });
            } catch (RuntimeException failure) {
                helper.fail("Failure-action fixture failed: " + failure);
            }
        });
    }

    private static void startDecreaseFailureAction(GameTestHelper helper) {
        readyFixture(helper, buildFailureActionFixture(helper), decrease -> beginDecrease(helper, decrease));
    }

    private static void beginDecrease(GameTestHelper helper, MachineControllerBlockEntity decrease) {
        var energy = RecipeResourceTicketGameTests.hatch(helper, decrease, "energy_a");
        energy.resources().energy().receiveEnergy(15, false);
        RecipeResourceTicketGameTests.hatch(helper, decrease, "item_in").resources().inventory()
                .setStackInSlot(0, new ItemStack(Items.MAGMA_BLOCK));
        var plan = RecipeSearch.begin(decrease).orElseThrow().advance(10_000).plan().orElseThrow();
        helper.assertTrue(
                plan.recipe().id().endsWith("/test_energy_paid_sand_decrease"),
                "Decrease fixture selected unexpected recipe: " + plan.recipe().id());
        helper.assertTrue(plan.start() == AtomicRecipeStarter.Result.STARTED, "Decrease fixture did not start");
        advanceDecreaseFixture(helper, decrease, energy, new RecipeRunEngine(), 1);
    }

    private static void advanceDecreaseFixture(GameTestHelper helper, MachineControllerBlockEntity decrease, MachineHatchBlockEntity energy, RecipeRunEngine engine, int attempt) {
        afterWorldTick(helper, helper.getLevel().getGameTime(), () -> {
            try {
                engine.tick(decrease, helper.getLevel());
                var waiting = decrease.runningRecipe().orElseThrow();
                if (attempt <= 3) {
                    helper.assertTrue(
                            waiting.progress() == attempt && energy.resources().energy().stored() == 15 - attempt * 5,
                            "Decrease fixture did not atomically pay one fee per world tick: " + attempt);
                    advanceDecreaseFixture(helper, decrease, energy, engine, attempt + 1);
                    return;
                }
                helper.assertTrue(
                        waiting.progress() == 2 && energy.resources().energy().stored() == 0 && engine.status() == RecipeRunStatus.WAITING_ENERGY,
                        "decrease did not reduce progress once or charged the missing tick: progress=" + waiting
                                .progress() + ", energy=" + energy.resources().energy().stored() + ", status=" + engine.status());
                helper.succeed();
            } catch (RuntimeException failure) {
                helper.fail("Decrease failure-action validation failed: " + failure);
            }
        });
    }

    private static void afterWorldTick(GameTestHelper helper, long previousTick, Runnable action) {
        helper.runAfterDelay(1, () -> {
            if (helper.getLevel().getGameTime() <= previousTick) {
                afterWorldTick(helper, previousTick, action);
                return;
            }
            action.run();
        });
    }

    private static MachineControllerBlockEntity buildFailureActionFixture(GameTestHelper helper) {
        // Explicitly loaded outside the GameTest ticking area: only this fixture's
        // engine advances the run, so automatic BE ticks cannot consume a test step.
        failureActionOrigin = helper.absolutePos(new BlockPos(7, 5, 7)).offset(10000, 0, 10000);
        for (int x : new int[] { -2, 2 }) {
            for (int z : new int[] { -2, 3 }) {
                var pos = new ChunkPos(failureActionOrigin.offset(x, 0, z));
                if (failureFixtureChunks.add(pos)) {
                    // Radius zero holds a FULL chunk without enabling block entity ticks.
                    helper.getLevel().getChunkSource().addRegionTicket(FAILURE_FIXTURE_TICKET, pos, 0, pos);
                }
                helper.getLevel().getChunk(pos.x, pos.z);
            }
        }

        return buildAt(helper, failureActionOrigin);
    }

    @AfterBatch(batch = "recipe_failure_policy_lifecycle")
    public static void clearFailureActionFixture(ServerLevel level) {
        if (failureActionOrigin == null) {
            return;
        }
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 3; z++) {
                    var position = failureActionOrigin.offset(x, y, z);
                    if (level.hasChunkAt(position)) {
                        level.setBlockAndUpdate(position, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        for (var pos : failureFixtureChunks) {
            level.getChunkSource().removeRegionTicket(FAILURE_FIXTURE_TICKET, pos, 0, pos);
        }
        failureFixtureChunks.clear();
        failureActionOrigin = null;
    }

    @GameTest(template = "empty16", batch = "fixed_fluid_input_lifecycle", timeoutTicks = 600)
    public static void fixed_fluid_input_is_required_during_search_and_consumed_at_start(GameTestHelper helper) {
        reloadFixture(helper, RecipeEnergyLifecycleGameTests::build, controller -> {
            try {
                var input = hatch(helper, "item_in");
                var fluid = hatch(helper, "fluid_a");
                input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ENDER_PEARL));
                var missing = RecipeSearch.begin(controller).orElseThrow().advance(10_000);
                helper.assertTrue(missing.plan().isEmpty(), "Fluid-input recipe was selectable without its required fluid");
                fluid.resources().fluids().fill(new FluidStack(Fluids.WATER, 40), FluidAction.EXECUTE);
                var plan = RecipeSearch.begin(controller).orElseThrow().advance(10_000).plan().orElseThrow();
                helper.assertTrue(plan.start() == AtomicRecipeStarter.Result.STARTED, "Fluid-input recipe did not start");
                helper.assertTrue(
                        fluid.resources().fluidTank().isEmpty() && input.resources().inventory().getStackInSlot(0).isEmpty(),
                        "Fluid-input startup did not atomically consume both resources");
                afterWorldTick(helper, controller.runningRecipe().orElseThrow().lastProgressTick(), () -> {
                    try {
                        controller.serverTick();
                        helper.assertTrue(
                                controller.runningRecipe().isEmpty() && count(hatch(helper, "item_out"), Items.QUARTZ) == 1,
                                "Fluid-input run did not finish exactly once: status=" + controller
                                        .recipeRunStatus() + ", run=" +
                                        controller.runningRecipe()
                                                .map(run -> run.progress() + "/" + run.duration()) +
                                        ", output=" + count(
                                                hatch(helper, "item_out"),
                                                Items.QUARTZ));
                        helper.succeed();
                    } catch (RuntimeException failure) {
                        helper.fail("Fluid-input run completion failed: " + failure);
                    }
                });
            } catch (RuntimeException failure) {
                helper.fail("Fluid-input startup validation failed: " + failure);
            }
        });
    }

    @GameTest(template = "empty16", batch = "recipe_energy_lifecycle", timeoutTicks = 600)
    public static void fixed_fluid_output_commits_with_item_output_atomically(GameTestHelper helper) {
        reloadFixture(helper, RecipeEnergyLifecycleGameTests::buildFluidOutput, controller -> {
            try {
                var input = hatch(helper, "item_in");
                input.resources().inventory().setStackInSlot(0, new ItemStack(Items.CHORUS_FRUIT));
                var plan = RecipeSearch.begin(controller).orElseThrow().advance(10_000).plan().orElseThrow();
                helper.assertTrue(plan.start() == AtomicRecipeStarter.Result.STARTED, "Fluid-output recipe did not start");
                var fluid = hatch(helper, "fluid_out");
                helper.assertTrue(fluid.resources().fluidTank().isEmpty(), "Fluid output was committed during startup");
                helper.runAfterDelay(2, () -> {
                    try {
                        controller.serverTick();
                        helper.assertTrue(
                                controller.runningRecipe().isEmpty() && count(hatch(helper, "item_out"), Items.IRON_INGOT) == 1 && fluid.resources().fluidTank().getFluid().getFluid() == Fluids.WATER && fluid.resources().fluidTank().getFluidAmount() == 40,
                                "Item and fluid outputs were not committed exactly once");
                        helper.succeed();
                    } catch (RuntimeException failure) {
                        helper.fail("Fluid-output completion failed: " + failure);
                    }
                });
            } catch (RuntimeException failure) {
                helper.fail("Fluid-output startup validation failed: " + failure);
            }
        });
    }

    @GameTest(template = "empty16", batch = "fluid_output_recovery", timeoutTicks = 1200)
    public static void fluid_outputs_check_admission_add_only_the_delta_and_resume_saved_pending_run(GameTestHelper helper) {
        reloadFixture(helper, RecipeEnergyLifecycleGameTests::buildFluidOutput, controller -> {
            var input = hatch(helper, "item_in");
            var fluid = hatch(helper, "fluid_out");
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.CHORUS_FRUIT));
            setFluid(fluid.resources(), new FluidStack(Fluids.WATER, 960));
            var search = RecipeSearch.begin(controller).orElseThrow();
            helper.assertTrue(search.advance(0).status() == RecipePlanner.Status.BUDGET_EXHAUSTED, "Zero budget did work");
            RecipeSearch.Result result;
            int calls = 0;
            do {
                result = search.advance(1);
                helper.assertTrue(result.workUsed() <= 1 && ++calls < 1000, "Fluid admission exceeded its work slice");
            } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
            var stale = result.plan().orElseThrow();
            helper.assertTrue(fluid.resources().fluidTank().getFluidAmount() == 960, "Search changed existing fluid");
            setFluid(fluid.resources(), new FluidStack(Fluids.WATER, 981));
            helper
                    .assertTrue(stale.start() == AtomicRecipeStarter.Result.STALE, "Output mutation retained startup authority");
            helper.assertTrue(
                    RecipeSearch.begin(controller).orElseThrow().advance(10_000).plan().isEmpty(),
                    "Insufficient fluid output capacity admitted a recipe");
            helper.assertTrue(
                    input.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "Failed admission consumed input");
            setFluid(fluid.resources(), new FluidStack(Fluids.LAVA, 960));
            var fallback = RecipeSearch.begin(controller).orElseThrow().advance(10_000).plan().orElseThrow();
            helper.assertTrue(
                    fallback.recipe().id().endsWith("/test_fluid_output_fallback"),
                    "Blocked water output did not fall through to the lower-priority lava recipe");
            setFluid(fluid.resources(), new FluidStack(Fluids.WATER, 960));
            var plan = RecipeSearch.begin(controller).orElseThrow().advance(10_000).plan().orElseThrow();
            helper.assertTrue(plan.start() == AtomicRecipeStarter.Result.STARTED, "Water recipe failed to start");
            helper.runAfterDelay(2, () -> {
                controller.serverTick();
                helper.assertTrue(
                        controller.runningRecipe().isEmpty() && fluid.resources().fluidTank().getFluidAmount() == 1000 && count(hatch(helper, "item_out"), Items.IRON_INGOT) == 1,
                        "Output to an existing stack did not add exactly 40 mB: " + controller.recipeRunStatus());
                readyFixture(helper, buildFluidOutput(helper), next -> savedPendingFluidOutput(helper, next));
            });
        });
    }

    @GameTest(template = "empty16", batch = "fluid_output_allocation", timeoutTicks = 600)
    public static void mixed_fluids_share_capacity_and_backtrack_between_unequal_tanks(GameTestHelper helper) {
        reloadFixture(helper, h -> {
            var controller = buildFluidOutput(h);
            place(h, controller.getBlockPos(), new BlockPos(0, -1, 1), "fluid_output_hatch_tiny");
            controller.bindMachine(id("test_recipe_fluid_allocation"));
            return controller;
        }, controller -> {
            var origin = controller.getBlockPos();
            var large = hatch(helper, "fluid_out");
            var small = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(origin.offset(0, -1, 1));
            hatch(helper, "item_in").resources().inventory().setStackInSlot(0, new ItemStack(Items.CHORUS_FRUIT));
            var search = RecipeSearch.begin(controller).orElseThrow();
            RecipeSearch.Result result;
            int calls = 0;
            do {
                result = search.advance(1);
                helper.assertTrue(result.workUsed() <= 1 && ++calls < 1000, "Exact fluid search failed to resume");
            } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
            helper.assertTrue(
                    large.resources().fluidTank().isEmpty() && small.resources().fluidTank().isEmpty(),
                    "Admission filled a tank");
            helper.assertTrue(
                    result.plan().orElseThrow().start() == AtomicRecipeStarter.Result.STARTED,
                    "Exact fluid-output assignment was incorrectly rejected");
            helper.runAfterDelay(2, () -> {
                controller.serverTick();
                helper.assertTrue(
                        controller.runningRecipe().isEmpty() && large.resources().fluidTank().getFluid().getFluid() == Fluids.LAVA && large.resources().fluidTank().getFluidAmount() == 1000 && small.resources().fluidTank().getFluid().getFluid() == Fluids.WATER && small.resources().fluidTank().getFluidAmount() == 100 && count(hatch(helper, "item_out"), Items.DIAMOND) == 1,
                        "Mixed fluids claimed capacity twice or used a greedy assignment");
                helper.succeed();
            });
        });
    }

    private static void savedPendingFluidOutput(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var input = hatch(helper, "item_in");
        var output = hatch(helper, "item_out");
        var fluid = hatch(helper, "fluid_out");
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.CHORUS_FRUIT));
        var plan = RecipeSearch.begin(controller).orElseThrow().advance(10_000).plan().orElseThrow();
        helper.assertTrue(plan.start() == AtomicRecipeStarter.Result.STARTED, "Pending fixture failed to start");
        var runId = controller.runningRecipe().orElseThrow().runId();
        // Only occupancy introduced after startup may leave this run blocked.
        setFluid(fluid.resources(), new FluidStack(Fluids.WATER, 980));
        helper.runAfterDelay(2, () -> {
            controller.serverTick();
            helper.assertTrue(
                    controller.runningRecipe().orElseThrow().pendingOutput() && output.resources().inventory().getStackInSlot(0).isEmpty() && fluid.resources().fluidTank().getFluidAmount() == 980,
                    "Blocked fluid output partially committed or lost its run: " + controller.recipeRunStatus());
            var restored = restoreController(helper, controller);
            helper.assertTrue(
                    restored.runningRecipe().orElseThrow().runId().equals(runId) && restored.runningRecipe().orElseThrow().pendingOutput() && restored.runningRecipe().orElseThrow().fluidOutputClaims(helper.getLevel().registryAccess()).getFirst()
                            .getAmount() == 40,
                    "Pending fluid claims were not restored with their run identity");
            fluid.resources().fluids().drain(20, FluidAction.EXECUTE);
            helper.runAfterDelay(2, () -> {
                restored.serverTick();
                helper.assertTrue(
                        restored.runningRecipe().isEmpty() && fluid.resources().fluidTank().getFluidAmount() == 1000 && count(output, Items.IRON_INGOT) == 1,
                        "Restored pending output did not resume: " + restored.recipeRunStatus());
                restored.serverTick();
                helper.assertTrue(
                        fluid.resources().fluidTank().getFluidAmount() == 1000 && count(output, Items.IRON_INGOT) == 1,
                        "Repeated finish duplicated output");
                helper.succeed();
            });
        });
    }

    private static void insufficientEnergyWaits(GameTestHelper helper, MachineControllerBlockEntity waitingController) {
        var waitingEnergy = hatch(helper, "energy_a");
        waitingEnergy.resources().energy().receiveEnergy(4, false);
        start(helper, waitingController, Items.SAND);
        helper.runAfterDelay(3, () -> {
            try {
                waitingController.serverTick();
                helper.assertTrue(
                        waitingController.runningRecipe().orElseThrow().progress() == 0 && waitingEnergy.resources().energy().stored() == 4,
                        "Insufficient FE changed progress or consumed a partial fee");
                waitingEnergy.resources().energy().receiveEnergy(1, false);
                helper.runAfterDelay(2, () -> {
                    try {
                        waitingController.serverTick();
                        helper.assertTrue(
                                waitingController.runningRecipe().isEmpty() && count(hatch(helper, "item_out"), Items.GOLD_INGOT) == 1 && waitingEnergy.resources().energy().stored() == 0,
                                "Run did not resume after the full FE fee became available");
                        readyFixture(helper, build(helper), next -> splitEnergyHatches(helper, next));
                    } catch (RuntimeException failure) {
                        helper.fail("FE wait recovery failed: " + failure);
                    }
                });
            } catch (RuntimeException failure) {
                helper.fail("FE wait-state validation failed: " + failure);
            }
        });
    }

    private static void splitEnergyHatches(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var energyA = hatch(helper, "energy_a");
        var energyB = hatch(helper, "energy_b");
        energyA.resources().energy().receiveEnergy(3, false);
        energyB.resources().energy().receiveEnergy(5, false);
        start(helper, controller, Items.GRAVEL);
        helper.runAfterDelay(2, () -> {
            try {
                controller.serverTick();
                helper.assertTrue(
                        controller.runningRecipe().isEmpty() && count(hatch(helper, "item_out"), Items.DIAMOND) == 1 && energyA.resources().energy().stored() == 0 && energyB.resources().energy().stored() == 0,
                        "FE fee was not atomically split across energy input hatches");
                readyFixture(helper, build(helper), next -> fluidFeeWaitsWithoutPartiallyCharging(helper, next));
            } catch (RuntimeException failure) {
                helper.fail("Multi-hatch FE payment failed: " + failure);
            }
        });
    }

    private static void fluidFeeWaitsWithoutPartiallyCharging(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var energy = hatch(helper, "energy_a");
        var fluidA = hatch(helper, "fluid_a");
        var fluidB = hatch(helper, "fluid_b");
        energy.resources().energy().receiveEnergy(5, false);
        fluidA.resources().fluids().fill(new FluidStack(Fluids.WATER, 30), FluidAction.EXECUTE);
        fluidB.resources().fluids().fill(new FluidStack(Fluids.LAVA, 20), FluidAction.EXECUTE);
        start(helper, controller, Items.NETHERRACK);
        helper.runAfterDelay(3, () -> {
            try {
                controller.serverTick();
                helper.assertTrue(
                        controller.runningRecipe().orElseThrow().progress() == 0 && energy.resources().energy().stored() == 5 && fluidA.resources().fluidTank().getFluidAmount() == 30 && fluidB.resources().fluidTank().getFluidAmount() == 20,
                        "Missing matching fluid partially charged a hybrid FE/fluid tick");
                var restored = restoreController(helper, controller);
                var restoredFluidFee = restored.runningRecipe().orElseThrow().fluidPerTick(helper.getLevel().registryAccess());
                helper.assertTrue(
                        restoredFluidFee.getFluid() == Fluids.WATER && restoredFluidFee.getAmount() == 50,
                        "Fluid fee was not restored from the frozen recipe definition");
                fluidA.resources().fluids().fill(new FluidStack(Fluids.WATER, 20), FluidAction.EXECUTE);
                helper.runAfterDelay(2, () -> {
                    try {
                        restored.serverTick();
                        helper.assertTrue(
                                restored.runningRecipe().isEmpty() && count(hatch(helper, "item_out"), Items.EMERALD) == 1 && energy.resources().energy().stored() == 0 && fluidA.resources().fluidTank().isEmpty() && fluidB.resources().fluidTank().getFluid().getFluid() == Fluids.LAVA,
                                "Hybrid fee did not resume atomically or consumed the wrong fluid");
                        readyFixture(helper, build(helper), next -> splitFluidHatches(helper, next));
                    } catch (RuntimeException failure) {
                        helper.fail("Hybrid FE/fluid fee recovery failed: " + failure);
                    }
                });
            } catch (RuntimeException failure) {
                helper.fail("Fluid shortage validation failed: " + failure);
            }
        });
    }

    private static void splitFluidHatches(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var fluidA = hatch(helper, "fluid_a");
        var fluidB = hatch(helper, "fluid_b");
        fluidA.resources().fluids().fill(new FluidStack(Fluids.WATER, 30), FluidAction.EXECUTE);
        fluidB.resources().fluids().fill(new FluidStack(Fluids.WATER, 20), FluidAction.EXECUTE);
        var rollback = fluidA.resources().fluids().acquire(fluidA.resources().resourceRevision(), 0);
        helper.assertTrue(rollback.drainExact(new FluidStack(Fluids.WATER, 10)), "Fluid lease could not prepare a debit");
        rollback.resolve(false);
        helper
                .assertTrue(fluidA.resources().fluidTank().getFluidAmount() == 30, "Rolled back fluid lease changed the tank");
        start(helper, controller, Items.OBSIDIAN);
        helper.runAfterDelay(2, () -> {
            try {
                controller.serverTick();
                helper.assertTrue(
                        controller.runningRecipe().isEmpty() && count(hatch(helper, "item_out"), Items.AMETHYST_SHARD) == 1 && fluidA.resources().fluidTank().isEmpty() && fluidB.resources().fluidTank().isEmpty(),
                        "Fluid fee was not split across matching input tanks");
                helper.succeed();
            } catch (RuntimeException failure) {
                helper.fail("Multi-hatch fluid fee failed: " + failure);
            }
        });
    }

    private static void reloadFixture(GameTestHelper helper, Function<GameTestHelper, MachineControllerBlockEntity> build, Consumer<MachineControllerBlockEntity> next) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> {
                    if (failure != null) {
                        helper.fail("FE recipe reload failed: " + failure);
                        return;
                    }
                    readyFixture(helper, build.apply(helper), next);
                }));
    }

    private static void readyFixture(GameTestHelper helper, MachineControllerBlockEntity controller, Consumer<MachineControllerBlockEntity> next) {
        // Fresh hatches invalidate the structure proof when NeoForge delivers onLoad.
        // Let that world tick finish before supplying any material or measuring fees.
        helper.runAfterDelay(2, () -> {
            confirm(helper, controller);
            next.accept(controller);
        });
    }

    private static MachineControllerBlockEntity build(GameTestHelper helper) {
        return buildAt(helper, helper.absolutePos(new BlockPos(7, 5, 7)));
    }

    private static MachineControllerBlockEntity buildAt(GameTestHelper helper, BlockPos origin) {
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 3; z++) {
                    helper.getLevel().setBlockAndUpdate(origin.offset(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        var pose = MachineOrientation.IDENTITY;
        helper.getLevel().setBlockAndUpdate(
                origin,
                MachineControllerBlock.withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), pose));
        place(helper, origin, new BlockPos(-1, 0, 1), "item_input_bus_normal");
        place(helper, origin, new BlockPos(1, 0, 1), "item_output_bus_normal");
        place(helper, origin, new BlockPos(0, 1, 1), "energy_input_hatch_normal");
        place(helper, origin, new BlockPos(0, -1, 1), "energy_input_hatch_normal");
        place(helper, origin, new BlockPos(1, 1, 1), "fluid_input_hatch_normal");
        place(helper, origin, new BlockPos(1, -1, 1), "fluid_input_hatch_normal");
        var controller = (MachineControllerBlockEntity) helper.getLevel().getBlockEntity(origin);
        controller.bindMachine(MACHINE);
        confirm(helper, controller);

        return controller;
    }

    private static MachineControllerBlockEntity buildFluidOutput(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 3; z++) {
                    helper.getLevel().setBlockAndUpdate(origin.offset(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        var pose = MachineOrientation.IDENTITY;
        helper.getLevel().setBlockAndUpdate(
                origin,
                MachineControllerBlock.withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), pose));
        place(helper, origin, new BlockPos(-1, 0, 1), "item_input_bus_normal");
        place(helper, origin, new BlockPos(1, 0, 1), "item_output_bus_normal");
        place(helper, origin, new BlockPos(0, 1, 1), "fluid_output_hatch_normal");
        var controller = (MachineControllerBlockEntity) helper.getLevel().getBlockEntity(origin);
        controller.bindMachine(id("test_recipe_fluid_output"));
        confirm(helper, controller);
        return controller;
    }

    private static MachineControllerBlockEntity restoreController(GameTestHelper helper, MachineControllerBlockEntity controller) {
        var level = helper.getLevel();
        var position = controller.getBlockPos();
        var state = controller.getBlockState();
        var saved = controller.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(position);
        var restored = (MachineControllerBlockEntity) BlockEntity
                .loadStatic(position, state, saved, level.registryAccess());
        level.setBlockEntity(restored);
        restored.onLoad();
        confirm(helper, restored);

        return restored;
    }

    private static void place(GameTestHelper helper, BlockPos origin, BlockPos local, String block) {
        helper.getLevel().setBlockAndUpdate(
                origin.offset(MachineOrientation.IDENTITY.toWorldOffset(local)),
                MachineRegistries.HATCHES.get(block).get().defaultBlockState());
    }

    private static void start(GameTestHelper helper, MachineControllerBlockEntity controller, Item input) {
        RecipeResourceTicketGameTests.hatch(helper, controller, "item_in").resources().inventory()
                .setStackInSlot(0, new ItemStack(input));
        var search = RecipeSearch.begin(controller).orElseThrow();
        var plan = search.advance(10_000).plan().orElseThrow();
        helper.assertTrue(plan.start() == AtomicRecipeStarter.Result.STARTED, "FE recipe did not start");
    }

    private static void confirm(GameTestHelper helper, MachineControllerBlockEntity controller) {
        for (int index = 0; index < 200 && !controller.canCommitProduction(); index++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.assertTrue(controller.canCommitProduction(), "FE recipe structure failed to confirm");
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, String part) {
        var anchor = findController(helper);
        var local = switch (part) {
            case "item_in" -> new BlockPos(-1, 0, 1);
            case "item_out" -> new BlockPos(1, 0, 1);
            case "energy_a" -> new BlockPos(0, 1, 1);
            case "energy_b" -> new BlockPos(0, -1, 1);
            case "fluid_a" -> new BlockPos(1, 1, 1);
            case "fluid_b" -> new BlockPos(1, -1, 1);
            case "fluid_out" -> new BlockPos(0, 1, 1);
            default -> throw new IllegalArgumentException("Unknown test port " + part);
        };

        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(anchor.offset(local));
    }

    private static BlockPos findController(GameTestHelper helper) {
        return helper.absolutePos(new BlockPos(7, 5, 7));
    }

    private static int count(MachineHatchBlockEntity hatch, Item item) {
        int count = 0;
        for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
            var stack = hatch.resources().inventory().getStackInSlot(slot);
            if (stack.is(item)) {
                count += stack.getCount();
            }
        }

        return count;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", path);
    }
}
