package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.Change;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.execution.FactoryParallelStarter;
import com.lw.modularmachine.machine.recipe.execution.FactoryRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.fillItemSlots;
import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;
import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class FactoryOutputPlanningGameTests {

    private static final String THREAD = "output_thread";
    private static final ResourceLocation MACHINE = id("test_factory_output_planning");
    // Capturing each paid run visits every installed resource binding before layout begins.
    private static final int TWO_RUN_PLAN_TICKS = 240;
    private static final int PARALLEL_PLAN_TICKS = 600;
    private static int savedBudget = -1;

    private static final class Fixture {

        FactoryControllerBlockEntity factory;
        MachineHatchBlockEntity input;
        MachineHatchBlockEntity output;
        MachineHatchBlockEntity fluid;
    }

    @AfterBatch(batch = "factory_output_component_copy")
    public static void clearComponentCallback(ServerLevel level) {
        TestOutputComponent.ON_OUTPUT_COPY.remove();
    }

    @GameTest(template = "empty16", batch = "factory_output_component_copy", timeoutTicks = 300)
    public static void output_copy_revalidates_an_unreported_change_to_another_slot(GameTestHelper helper) {
        var fixture = build(helper);
        var inventory = fixture.output.resources().inventory();
        var marker = new ItemStack(Items.STICK);
        marker.set(TestOutputComponent.TYPE, 1);
        inventory.setStackInSlot(1, marker);
        inventory.setStackInSlot(2, new ItemStack(Items.FLINT));
        long[] editTick = { -1L };
        TestOutputComponent.ON_OUTPUT_COPY.set(() -> {
            long revision = fixture.output.resources().resourceRevision();
            menuSlots(fixture.output.resources()).getStackInSlot(2).grow(1);
            helper.assertTrue(
                    fixture.output.resources().resourceRevision() == revision,
                    "Component edit unexpectedly changed revision");
            editTick[0] = helper.getLevel().getGameTime();
        });
        fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
        until(helper, 200, () -> countIron(fixture) == 1, () -> {
            helper.assertTrue(
                    editTick[0] >= 0 && inventory.getStackInSlot(2).getCount() == 2,
                    "Output replacement overwrote an in-place slot edit during component serialization");
            helper.assertTrue(
                    fixture.fluid.resources().fluidTank().getFluidAmount() == 40 && fixture.input.resources().inventory().getStackInSlot(0).isEmpty(),
                    "Replanning must settle the paid outputs exactly once");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "factory_locked_restart", timeoutTicks = 400)
    public static void locked_item_only_restart_debits_current_components_in_mixed_catalog(GameTestHelper helper) {
        var machine = id("test_recipe_lifecycle");
        var recipe = id("mmcece/test_lifecycle_locked_item_only");
        var fixture = build(helper, machine, recipe);
        after(helper, () -> {
            confirm(helper, fixture.factory);
            fixture.factory.serverTick();
            var catalog = MachineRecipeService.catalogFor(fixture.factory).orElseThrow();
            var exact = catalog.recipes().candidate(id("mmcece/test_lifecycle_simple").toString()).orElseThrow();
            var alias = catalog.recipes().candidate(recipe.toString()).orElseThrow();
            helper.assertTrue(
                    !exact.inputs().getFirst().key().ignoresComponents() && alias.inputs().getFirst().key().ignoresComponents(),
                    "Expected exact and item-only recipes for dirt in the same catalog");
            var firstStack = new ItemStack(Items.DIRT);
            firstStack.set(DataComponents.CUSTOM_NAME, Component.literal("first physical components"));
            fixture.input.resources().inventory().setStackInSlot(0, firstStack);
            var allowed = Set.of(recipe.toString());
            var first = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed).orElseThrow();
            var initial = first.advance(65_536).plan().orElseThrow();
            helper.assertTrue(
                    FactoryRecipeStarter.start(fixture.factory, THREAD, initial, 65_536) == FactoryRecipeStarter.Result.STARTED,
                    "Cold item-only search failed to debit the named physical input");
            var hint = first.lockedRestart(recipe.toString());
            helper.assertTrue(hint != null, "Locked item-only recipe did not yield a single-route hint");
            until(helper, 100, () -> fixture.factory.run(THREAD).isEmpty(), () -> {
                var nextStack = new ItemStack(Items.DIRT);
                nextStack.set(DataComponents.CUSTOM_NAME, Component.literal("second physical components"));
                fixture.input.resources().inventory().setStackInSlot(2, nextStack);
                fixture.input.resources().inventory().setStackInSlot(3, new ItemStack(Items.DIRT));
                var cold = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed).orElseThrow();
                var hot = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed, hint).orElseThrow();
                var coldPlan = cold.advance(65_536).plan().orElseThrow();
                var hotPlan = hot.advance(65_536).plan().orElseThrow();
                var debit = hotPlan.deductions().getFirst();
                helper.assertTrue(
                        hot.totalWork() < cold.totalWork() && hotPlan.deductions().equals(coldPlan.deductions()) && debit.slot().slot() == 2 && !debit.key().ignoresComponents() && debit.key().matches(nextStack) && !debit.key().matches(firstStack),
                        "Hot item-only search lost the physical components or selected another slot");
                helper.assertTrue(
                        FactoryRecipeStarter.start(fixture.factory, THREAD, hotPlan, 65_536) == FactoryRecipeStarter.Result.STARTED && fixture.input.resources().inventory().getStackInSlot(2).isEmpty() && fixture.input.resources().inventory().getStackInSlot(3).getCount() == 1,
                        "Hot item-only start did not debit the chosen named item exactly once");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty16", batch = "factory_locked_restart", timeoutTicks = 400)
    public static void locked_restart_replans_changed_slots_and_falls_back_for_grouped_routes(GameTestHelper helper) {
        var fixture = build(helper);
        after(helper, () -> {
            confirm(helper, fixture.factory);
            fixture.factory.serverTick();
            for (var phase : List.of(RecipePreparationEvents.Type.POST_CHECK, RecipePreparationEvents.Type.PRE_TICK)) {
                var empty = RecipePreparationHandlers
                        .begin(fixture.factory, id("unregistered_prepare_check"), THREAD, phase, 3, null);
                helper.assertTrue(
                        empty.current() && empty.complete() && !empty.rejected() && empty.parallelism() == 3 && empty.advance(0) == 0,
                        "An unsubscribed preparation phase changed its admission or budget");
            }
            var recipe = fixture.factory.scheduler().requireChannel(THREAD).lockedRecipe().toString();
            var catalog = MachineRecipeService.catalogFor(fixture.factory).orElseThrow();
            var allowed = Set.of(recipe);
            fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
            fixture.input.resources().inventory().setStackInSlot(1, new ItemStack(Items.GOLD_INGOT));
            fixture.input.resources().inventory().setStackInSlot(2, new ItemStack(Items.FLINT));
            var first = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed).orElseThrow();
            var original = first.advance(65_536).plan().orElseThrow();
            helper.assertTrue(
                    FactoryRecipeStarter.start(fixture.factory, THREAD, original, 65_536) == FactoryRecipeStarter.Result.STARTED,
                    "Initial locked recipe failed to debit the first slot");
            var hint = first.lockedRestart(recipe);
            helper.assertTrue(hint != null, "Locked single-route start produced no restart metadata");
            until(helper, 100, () -> fixture.factory.run(THREAD).isEmpty(), () -> {
                var empty = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed, hint).orElseThrow();
                helper.assertTrue(
                        empty.advance(65_536).status() == RecipePlanner.Status.NO_MATCH,
                        "Locked restart reused a paid input after it was consumed");
                var namedDirt = new ItemStack(Items.DIRT);
                namedDirt.set(DataComponents.CUSTOM_NAME, Component.literal("different input components"));
                fixture.input.resources().inventory().setStackInSlot(3, namedDirt);
                var different = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed, hint).orElseThrow();
                helper.assertTrue(
                        different.advance(65_536).status() == RecipePlanner.Status.NO_MATCH,
                        "Single-input restart accepted a different component stack");
                fixture.input.resources().inventory().setStackInSlot(3, new ItemStack(Items.DIRT));
                var storedWater = fixture.fluid.resources().fluidTank().getFluid().copy();
                setFluid(fixture.fluid.resources(), new FluidStack(Fluids.LAVA, 100));
                var blocked = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed, hint).orElseThrow();
                helper.assertTrue(
                        blocked.advance(65_536).status() == RecipePlanner.Status.NO_MATCH,
                        "Locked restart skipped a resource strategy's current output check");
                setFluid(fixture.fluid.resources(), storedWater);
                var cold = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed).orElseThrow();
                var hot = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed, hint).orElseThrow();
                var coldPlan = cold.advance(65_536).plan().orElseThrow();
                var hotPlan = hot.advance(65_536).plan().orElseThrow();
                helper.assertTrue(
                        hot.totalWork() + 4 <= cold.totalWork() && hotPlan != original && hotPlan.deductions().equals(coldPlan.deductions()) && hotPlan.deductions().getFirst().slot().slot() == 3,
                        "Locked restart did not narrow search work and rebuild the debit from slot 3: " + hot
                                .totalWork() + " / " + cold.totalWork());
                helper.assertTrue(
                        fixture.input.inputGroup().configureInputGroup(1, fixture.input.inputGroup().revision()),
                        "Could not create a second route");
                var grouped = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed, hint).orElseThrow();
                var groupedCold = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, allowed).orElseThrow();
                var groupedPlan = grouped.advance(65_536).plan().orElseThrow();
                var groupedColdPlan = groupedCold.advance(65_536).plan().orElseThrow();
                helper.assertTrue(
                        grouped.totalWork() == groupedCold.totalWork() && grouped.lockedRestart(recipe) == null && groupedPlan.deductions().equals(groupedColdPlan.deductions()),
                        "A multi-route search accepted stale single-route metadata");
                helper.assertTrue(
                        FactoryRecipeStarter
                                .start(fixture.factory, THREAD, groupedPlan, 65_536) == FactoryRecipeStarter.Result.STARTED && fixture.input.resources().inventory().getStackInSlot(3).isEmpty() && countIron(fixture) == 1,
                        "Replanned factory start did not commit exactly one debit");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty16", batch = "factory_locked_restart")
    public static void single_start_rechecks_live_output_space_before_payment(GameTestHelper helper) {
        var fixture = build(helper);
        after(helper, () -> {
            confirm(helper, fixture.factory);
            fixture.factory.serverTick();
            var input = fixture.input.resources().inventory();
            var output = fixture.output.resources().inventory();
            input.setStackInSlot(0, new ItemStack(Items.DIRT));
            var blocked = selectOutputRecipe(fixture);
            fillItemSlots(fixture.output, new ItemStack(Items.STONE, 64));
            var result = FactoryRecipeStarter.start(fixture.factory, THREAD, blocked, 65_536);
            helper.assertTrue(
                    result == FactoryRecipeStarter.Result.STALE && input.getStackInSlot(0).getCount() == 1 && fixture.factory.run(THREAD).isEmpty(),
                    "A filled output bus did not invalidate an unpaid start: " + result);

            output.setStackInSlot(0, ItemStack.EMPTY);
            var fits = selectOutputRecipe(fixture);
            output.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 63));
            result = FactoryRecipeStarter.start(fixture.factory, THREAD, fits, 65_536);
            helper.assertTrue(
                    result == FactoryRecipeStarter.Result.STARTED && input.getStackInSlot(0).isEmpty() && countIron(fixture) == 63,
                    "A compatible changed output should retain an exact fit: " + result);
            until(helper, 100, () -> fixture.factory.run(THREAD).isEmpty(), () -> {
                helper.assertTrue(countIron(fixture) == 64 && fixture.fluid.resources().fluidTank().getFluidAmount() == 40,
                        "Single start did not settle exactly once");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty16", batch = "factory_locked_restart")
    public static void parallel_start_rechecks_whole_batch_after_output_change(GameTestHelper helper) {
        var fixture = build(helper);
        after(helper, () -> {
            confirm(helper, fixture.factory);
            fixture.factory.serverTick();
            var input = fixture.input.resources().inventory();
            var tank = fixture.fluid.resources().fluidTank();
            int capacity = tank.getCapacity();
            input.setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            var batch = selectOutputRecipe(fixture);
            var result = FactoryParallelStarter.commit(fixture.factory, THREAD, batch, 2, 1);
            helper.assertTrue(result == FactoryParallelStarter.Result.CHECK_PENDING, "Batch bypassed its single-work budget");
            setFluid(fixture.fluid.resources(), new FluidStack(Fluids.WATER, capacity - 79));
            result = FactoryParallelStarter.commit(fixture.factory, THREAD, batch, 2, 65_536);
            helper.assertTrue(
                    result == FactoryParallelStarter.Result.STALE && input.getStackInSlot(0).getCount() == 2 && fixture.factory.runSet(THREAD).runs().isEmpty() && tank.getFluidAmount() == capacity - 79,
                    "Space for one run admitted a two-run batch: " + result);

            var fits = selectOutputRecipe(fixture);
            setFluid(fixture.fluid.resources(), new FluidStack(Fluids.WATER, capacity - 80));
            var output = fixture.output.resources().inventory();
            int slices = 0;
            do {
                helper.assertTrue(input.getStackInSlot(0).getCount() == 2 && fixture.factory.runSet(THREAD).runs().isEmpty(),
                        "A pending batch paid or published a partial run");
                // Only slot zero is needed for this batch. Unrelated transfers on the same
                // bus must not starve the pending layout or replace fresh contents.
                output.setStackInSlot(1, new ItemStack(Items.COBBLESTONE, 1 + slices % 2));
                result = FactoryParallelStarter.commit(fixture.factory, THREAD, fits, 2, 1);
                slices++;
            } while (result == FactoryParallelStarter.Result.CHECK_PENDING && slices < 1024);
            helper.assertTrue(
                    result == FactoryParallelStarter.Result.STARTED && input.getStackInSlot(0).isEmpty() && fixture.factory.runSet(THREAD).runs().size() == 2,
                    "Batch did not recognize available space after " + slices + " slices: " + result);
            int retained = output.getStackInSlot(1).getCount();
            until(helper, 100, () -> fixture.factory.runSet(THREAD).runs().isEmpty(), () -> {
                helper.assertTrue(countIron(fixture) == 2 && tank.getFluidAmount() == capacity, "Batch output did not settle exactly once");
                helper.assertTrue(output.getStackInSlot(1).is(Items.COBBLESTONE) && output.getStackInSlot(1).getCount() == retained,
                        "Settlement replaced unrelated slot contents");
                helper.succeed();
            });
        });
    }

    private static RecipeStartPlan selectOutputRecipe(Fixture fixture) {
        var recipe = fixture.factory.scheduler().requireChannel(THREAD).lockedRecipe().toString();
        var catalog = MachineRecipeService.catalogFor(fixture.factory).orElseThrow();
        var search = RecipeSearch.beginFactory(fixture.factory, THREAD, catalog, Set.of(recipe)).orElseThrow();
        return search.advance(65_536).plan().orElseThrow();
    }

    @GameTest(template = "empty16", batch = "factory_output_planning")
    public static void same_tick_factory_capture_reuses_only_current_hatch_contents(GameTestHelper helper) {
        var fixture = build(helper);
        var before = RecipeExecutionTicket.captureTickItems(fixture.factory).orElseThrow();
        helper.assertTrue(
                RecipeExecutionTicket.captureTickItems(fixture.factory).orElseThrow() == before,
                "Unchanged item ports were captured twice in one tick");
        fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.FLINT, 2));
        var after = RecipeExecutionTicket.captureTickItems(fixture.factory).orElseThrow();
        helper.assertTrue(
                after != before && !before.dependenciesCurrent(),
                "Same-tick inventory mutation kept the old item ticket current");
        var live = menuSlots(fixture.input.resources()).getStackInSlot(0);
        var name = Component.literal("before");
        live.set(DataComponents.CUSTOM_NAME, name);
        var firstFull = RecipeExecutionTicket.capture(fixture.factory).orElseThrow();
        var firstHatch = firstFull.hatches().stream().filter(hatch -> hatch.position().equals(fixture.input.getBlockPos()))
                .findFirst().orElseThrow();
        live.grow(1);
        var nextFull = RecipeExecutionTicket.capture(fixture.factory).orElseThrow();
        var nextHatch = nextFull.hatches().stream().filter(hatch -> hatch.position().equals(fixture.input.getBlockPos()))
                .findFirst().orElseThrow();
        helper.assertTrue(
                firstHatch.itemAmount(0) == 2 && nextHatch.itemAmount(0) == 3 && !firstFull.dependenciesCurrent(),
                "Reusing detached components changed an earlier ticket's count");
        name.append(" edited");
        var changed = RecipeExecutionTicket.capture(fixture.factory).orElseThrow();
        var changedHatch = changed.hatches().stream().filter(hatch -> hatch.position().equals(fixture.input.getBlockPos()))
                .findFirst().orElseThrow();
        helper.assertTrue(
                !nextFull.dependenciesCurrent() && !nextHatch.itemKey(0).equals(changedHatch.itemKey(0)) && changedHatch.itemKey(0).matches(live),
                "A nested component edit was missed by a fresh factory ticket");
        helper.succeed();
    }

    @AfterBatch(batch = "factory_output_planning")
    public static void cleanup(ServerLevel level) {
        if (savedBudget >= 0) {
            MachineConfig.FACTORY_OUTPUT_WORK.set(savedBudget);
            savedBudget = -1;
        }
    }

    @GameTest(template = "empty16", batch = "factory_output_planning", timeoutTicks = 1000)
    public static void factory_output_sessions_resume_after_blockage_rebuild_and_input_changes(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> after(helper, () -> {
                    if (failure != null) {
                        helper.fail("Factory output reload failed: " + failure);
                        return;
                    }
                    savedBudget = MachineConfig.FACTORY_OUTPUT_WORK.get();
                    MachineConfig.FACTORY_OUTPUT_WORK.set(1);
                    var fixture = build(helper);
                    fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
                    fixture.factory.serverTick();
                    until(helper, 100, () -> {
                        fixture.factory.serverTick();
                        var runs = fixture.factory.runSet(THREAD).runs();

                        return runs.size() == 2 && runs.stream().allMatch(run -> run.pendingOutput());
                    }, () -> {
                        var thread = fixture.factory.scheduler().channel(THREAD);
                        helper.assertTrue(
                                thread.state() == FactoryThreadState.State.WAITING && thread.reason() == FactoryThreadState.Reason.OUTPUT_PLANNING,
                                "Finished recipe was reported as output blocked before output planning");
                        blockBothOutputs(helper, fixture);
                    });
                })));
    }

    @AfterBatch(batch = "factory_output_continuous")
    public static void cleanupContinuous(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = "factory_batch_output_budget")
    public static void cleanupBatchOutput(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = "factory_scoped_output")
    public static void cleanupScopedOutput(ServerLevel level) {
        cleanup(level);
    }

    @AfterBatch(batch = "factory_shared_selector_output")
    public static void cleanupSharedSelectorOutput(ServerLevel level) {
        cleanup(level);
    }

    @GameTest(template = "empty16", batch = "factory_shared_selector_output", timeoutTicks = 460)
    public static void paid_output_settles_while_either_same_selector_bus_changes(GameTestHelper helper) {
        var level = helper.getLevel();
        var secondPos = helper.absolutePos(new BlockPos(7, 4, 8));
        level.setBlockAndUpdate(secondPos, MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var second = (MachineHatchBlockEntity) level.getBlockEntity(secondPos);
        var fixture = build(helper, id("test_factory_shared_output"), id("mmcece/test_factory_shared_output"));
        savedBudget = MachineConfig.FACTORY_OUTPUT_WORK.get();
        MachineConfig.FACTORY_OUTPUT_WORK.set(4);
        fixture.output.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 8));
        second.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 8));
        settleUnderChurn(helper, fixture, second, () -> {
            helper.assertTrue(countIron(fixture) == 9, "The stable first stack did not receive the paid output");
            settleUnderChurn(helper, fixture, fixture.output, () -> {
                var first = fixture.output.resources().inventory().getStackInSlot(0);
                var last = second.resources().inventory().getStackInSlot(0);
                helper.assertTrue(
                        first.is(Items.IRON_INGOT) && last.is(Items.IRON_INGOT) && first.getCount() + last.getCount() == 18 && fixture.input.resources().inventory().getStackInSlot(0).isEmpty(),
                        "Two paid runs must add exactly two ingots to the partial stacks");
                cleanup(level);
                helper.succeed();
            });
        });
    }

    private static void settleUnderChurn(GameTestHelper helper, Fixture fixture, MachineHatchBlockEntity noisy, Runnable next) {
        fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
        until(
                helper,
                100,
                () -> fixture.factory.run(THREAD).map(run -> run.pendingOutput()).orElse(false),
                () -> until(helper, 100, () -> {
                    int amount = 1 + (int) (helper.getLevel().getGameTime() % 32);
                    noisy.resources().inventory().setStackInSlot(1, new ItemStack(Items.FLINT, amount));
                    fixture.factory.serverTick();
                    var live = noisy.resources().inventory().getStackInSlot(1);
                    helper.assertTrue(
                            live.is(Items.FLINT) && live.getCount() == amount,
                            "Planning overwrote the pipe's last change");
                    return fixture.factory.run(THREAD).isEmpty();
                }, next));
    }

    @GameTest(template = "empty16", batch = "factory_scoped_output", timeoutTicks = 500)
    public static void unrelated_output_churn_preserves_planning_and_target_changes_still_block(GameTestHelper helper) {
        var level = helper.getLevel();
        var otherPos = helper.absolutePos(new BlockPos(7, 4, 8));
        level.setBlockAndUpdate(otherPos, MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var other = (MachineHatchBlockEntity) level.getBlockEntity(otherPos);
        var fixture = build(helper, id("test_factory_scoped_output"), id("mmcece/test_factory_scoped_output"));
        savedBudget = MachineConfig.FACTORY_OUTPUT_WORK.get();
        MachineConfig.FACTORY_OUTPUT_WORK.set(1);
        fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
        until(helper, 100, () -> fixture.factory.run(THREAD).map(run -> run.pendingOutput()).orElse(false), () -> {
            var paid = fixture.factory.run(THREAD).orElseThrow().runId();
            Runnable churn = () -> {
                int amount = 1 + (int) (level.getGameTime() % 32);
                other.resources().inventory().setStackInSlot(0, new ItemStack(Items.FLINT, amount));
                setFluid(fixture.fluid.resources(), new FluidStack(Fluids.WATER, amount));
                fixture.factory.serverTick();
                helper.assertTrue(
                        other.resources().inventory().getStackInSlot(0).getCount() == amount && fixture.fluid.resources().fluidTank().getFluidAmount() == amount,
                        "Output planning overwrote unrelated storage");
            };
            int[] visits = { 0 };
            until(helper, 150, () -> {
                if (++visits[0] == 7) {
                    for (int slot = 0; slot < fixture.output.resources().inventory().getSlots(); slot++) {
                        fixture.output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                    }
                }
                churn.run();
                return reason(fixture) == FactoryThreadState.Reason.OUTPUT_BLOCKED;
            }, () -> {
                helper.assertTrue(
                        countIron(fixture) == 0 && fixture.factory.run(THREAD).orElseThrow().runId().equals(paid),
                        "A full target should retain the original paid run");
                fixture.output.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
                until(helper, 150, () -> {
                    churn.run();
                    return fixture.factory.run(THREAD).isEmpty();
                }, () -> {
                    helper.assertTrue(
                            countIron(fixture) == 1 && fixture.input.resources().inventory().getStackInSlot(0).isEmpty(),
                            "Output did not settle exactly once under continuous unrelated output changes");
                    cleanup(level);
                    helper.succeed();
                });
            });
        });
    }

    @GameTest(template = "empty16", batch = "factory_batch_output_budget", timeoutTicks = 2 * PARALLEL_PLAN_TICKS + 300)
    public static void parallel_output_claims_share_the_layout_budget_and_resume_after_blockage(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> after(helper, () -> {
                    if (failure != null) {
                        helper.fail("Parallel output reload failed: " + failure);
                        return;
                    }
                    beginParallelOutput(helper);
                })));
    }

    private static void beginParallelOutput(GameTestHelper helper) {
        var fixture = build(helper);
        after(helper, () -> {
            confirm(helper, fixture.factory);
            int copies = 8;
            var row = fixture.factory.scheduler().requireChannel(THREAD);
            fixture.factory.threadConfiguration().replaceThreads(
                    List.of(row.withUpgradeSnapshot(new UpgradeSnapshot(row.upgradeRevision() + 1, copies, 1, 1, 1, 1, 1, 1))));
            var thread = fixture.factory.scheduler().requireChannel(THREAD);
            helper.assertTrue(
                    fixture.factory.threadConfiguration()
                            .update(THREAD, thread.revision(), Change.parallelLimit(copies, thread.upgradeRevision())),
                    "Could not configure eight factory instances");
            savedBudget = MachineConfig.FACTORY_OUTPUT_WORK.get();
            MachineConfig.FACTORY_OUTPUT_WORK.set(1);
            fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, copies));
            until(helper, 100, () -> fixture.factory.runSet(THREAD).runs().size() == copies, () -> {
                setFluid(fixture.fluid.resources(), new FluidStack(Fluids.LAVA, 100));
                until(
                        helper,
                        100,
                        () -> fixture.factory.runSet(THREAD).runs().stream().allMatch(run -> run.pendingOutput()),
                        () -> {
                            helper.runAfterDelay(12, () -> {
                                helper.assertTrue(
                                        reason(fixture) == FactoryThreadState.Reason.OUTPUT_PLANNING && fixture.factory.runSet(THREAD).runs().size() == copies && countIron(fixture) == 0,
                                        "Eight paid item/fluid rows reached a blocked tank before the twelve one-work slices elapsed");
                                until(
                                        helper,
                                        PARALLEL_PLAN_TICKS,
                                        () -> reason(fixture) == FactoryThreadState.Reason.OUTPUT_BLOCKED,
                                        () -> resumeBlockedBatch(helper, fixture, copies));
                            });
                        });
            });
        });
    }

    private static void resumeBlockedBatch(GameTestHelper helper, Fixture fixture, int copies) {
        helper.assertTrue(
                fixture.factory.runSet(THREAD).runs().size() == copies && countIron(fixture) == 0,
                "Blocked fluid output released a paid run or committed a partial item output");
        setFluid(fixture.fluid.resources(), FluidStack.EMPTY);
        until(helper, PARALLEL_PLAN_TICKS, () -> fixture.factory.runSet(THREAD).runs().isEmpty(), () -> {
            helper.assertTrue(
                    countIron(fixture) == copies && fixture.fluid.resources().fluidTank().getFluidAmount() == copies * 40 && fixture.input.resources().inventory().getStackInSlot(0).isEmpty(),
                    "Budgeted output lost or duplicated frozen products");
            cleanup(helper.getLevel());
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "factory_output_continuous", timeoutTicks = 400)
    public static void available_outputs_commit_and_next_recipe_starts_in_the_completion_tick(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> after(helper, () -> {
                    if (failure != null) {
                        helper.fail("Factory output reload failed: " + failure);
                        return;
                    }
                    savedBudget = MachineConfig.FACTORY_OUTPUT_WORK.get();
                    MachineConfig.FACTORY_OUTPUT_WORK.set(65_536);
                    var fixture = build(helper);
                    var thread = fixture.factory.scheduler().channel(THREAD);
                    helper.assertTrue(
                            fixture.factory.threadConfiguration()
                                    .update(THREAD, thread.revision(), Change.parallelLimit(1, thread.upgradeRevision())),
                            "Could not set single-run factory throughput for seamless completion test");
                    fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
                    until(helper, 100, () -> {
                        fixture.factory.serverTick();
                        var runs = fixture.factory.runSet(THREAD).runs();
                        return runs.size() == 1 && fixture.input.resources().inventory().getStackInSlot(0).getCount() == 1;
                    }, () -> until(helper, 100, () -> {
                        fixture.factory.serverTick();
                        var runs = fixture.factory.runSet(THREAD).runs();
                        return countIron(fixture) == 1 && fixture.fluid.resources().fluidTank().getFluidAmount() == 40 && runs.size() == 1 && !runs.getFirst().pendingOutput() && fixture.input.resources().inventory().getStackInSlot(0).isEmpty();
                    }, () -> {
                        helper.assertTrue(
                                fixture.factory.scheduler().channel(THREAD).state() == FactoryThreadState.State.RUNNING,
                                "Next recipe did not start after same-tick output commit");
                        cleanup(helper.getLevel());
                        helper.succeed();
                    }));
                })));
    }

    private static void blockBothOutputs(GameTestHelper helper, Fixture fixture) {
        for (int index = 0; index < 200; index++) {
            fixture.factory.serverTick();
        }
        helper.assertTrue(
                countIron(fixture) == 0 && fixture.fluid.resources().fluidTank().isEmpty(),
                "Repeated same-tick calls bypassed the output planning budget");
        for (int slot = 0; slot < fixture.output.resources().inventory().getSlots(); slot++) {
            fixture.output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
        }
        setFluid(fixture.fluid.resources(), new FluidStack(Fluids.LAVA, 1000));
        until(helper, TWO_RUN_PLAN_TICKS, () -> {
            fixture.factory.serverTick();

            return reason(fixture) == FactoryThreadState.Reason.OUTPUT_BLOCKED;
        }, () -> rebuildBlockedFactory(helper, fixture));
    }

    private static void rebuildBlockedFactory(GameTestHelper helper, Fixture fixture) {
        var level = helper.getLevel();
        var factory = fixture.factory;
        var position = factory.getBlockPos();
        var state = factory.getBlockState();
        var identities = factory.runSet(THREAD).runs().stream().map(run -> run.runId()).toList();
        var saved = factory.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(position);
        fixture.factory = (FactoryControllerBlockEntity) BlockEntity
                .loadStatic(position, state, saved, level.registryAccess());
        level.setBlockEntity(fixture.factory);
        fixture.factory.onLoad();
        confirm(helper, fixture.factory);
        helper.assertTrue(
                fixture.factory.runSet(THREAD).runs().stream().map(run -> run.runId()).toList().equals(identities),
                "Rebuilding the output planner replaced frozen run identities");
        for (int slot = 0; slot < fixture.output.resources().inventory().getSlots(); slot++) {
            fixture.output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
        }
        until(helper, TWO_RUN_PLAN_TICKS, () -> {
            fixture.factory.serverTick();

            return reason(fixture) == FactoryThreadState.Reason.OUTPUT_BLOCKED;
        }, () -> {
            helper.assertTrue(
                    countIron(fixture) == 0 && fixture.factory.runSet(THREAD).runs().size() == 2 && fixture.fluid.resources().fluidTank().getFluid().getFluid() == Fluids.LAVA,
                    "Fluid blockage partially committed item outputs or discarded paid runs");
            fixture.fluid.resources().fluids().drain(Integer.MAX_VALUE, FluidAction.EXECUTE);
            awaitCompletion(helper, fixture, 2, () -> startSingleRun(helper, fixture));
        });
    }

    private static void awaitCompletion(GameTestHelper helper, Fixture fixture, int expectedIron, Runnable next) {
        until(helper, TWO_RUN_PLAN_TICKS, () -> {
            fixture.input.resources().inventory()
                    .setStackInSlot(0, new ItemStack(Items.COBBLESTONE, (int) (helper.getLevel().getGameTime() % 63) + 1));
            fixture.factory.serverTick();
            int iron = countIron(fixture);
            int water = fixture.fluid.resources().fluidTank().getFluidAmount();
            int beforeIron = expectedIron == 2 ? 0 : 2;
            int beforeWater = beforeIron * 40;
            helper.assertTrue(
                    iron == beforeIron && water == beforeWater || iron == expectedIron && water == expectedIron * 40,
                    "Item and fluid outputs were not committed in the same transaction");

            return fixture.factory.runSet(THREAD).runs().isEmpty();
        }, () -> {
            helper.assertTrue(
                    countIron(fixture) == expectedIron && fixture.fluid.resources().fluidTank().getFluidAmount() == expectedIron * 40,
                    "Budgeted output planning lost, duplicated, or starved frozen outputs");
            next.run();
        });
    }

    private static void startSingleRun(GameTestHelper helper, Fixture fixture) {
        var thread = fixture.factory.scheduler().channels().getFirst();
        helper.assertTrue(
                fixture.factory.threadConfiguration()
                        .update(THREAD, thread.revision(), Change.parallelLimit(1, thread.upgradeRevision())),
                "Could not switch the same output engine to a single run");
        fixture.input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
        until(helper, 100, () -> {
            fixture.factory.serverTick();

            return fixture.factory.runSet(THREAD).runs().size() == 1;
        }, () -> awaitCompletion(helper, fixture, 3, () -> {
            cleanup(helper.getLevel());
            helper.succeed();
        }));
    }

    private static Fixture build(GameTestHelper helper) {
        return build(helper, MACHINE, id("mmcece/test_factory_output_planning"));
    }

    private static Fixture build(GameTestHelper helper, ResourceLocation machine, ResourceLocation recipe) {
        var level = helper.getLevel();
        var position = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(position, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
        level.setBlockAndUpdate(
                position.offset(-1, 0, 1),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                position.offset(1, 0, 1),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                position.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("fluid_output_hatch_normal").get().defaultBlockState());
        var fixture = new Fixture();
        fixture.factory = (FactoryControllerBlockEntity) level.getBlockEntity(position);
        fixture.factory.bindMachine(machine);
        fixture.factory.threadConfiguration().replaceThreads(
                List.of(
                        new FactoryThreadState(
                                THREAD,
                                machine,
                                recipe,
                                true,
                                0,
                                2,
                                0,
                                FactoryThreadState.State.IDLE,
                                FactoryThreadState.Reason.NONE,
                                0,
                                new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1))));
        fixture.input = (MachineHatchBlockEntity) level.getBlockEntity(position.offset(-1, 0, 1));
        fixture.output = (MachineHatchBlockEntity) level.getBlockEntity(position.offset(1, 0, 1));
        fixture.fluid = (MachineHatchBlockEntity) level.getBlockEntity(position.offset(0, 1, 1));
        confirm(helper, fixture.factory);

        return fixture;
    }

    private static void confirm(GameTestHelper helper, FactoryControllerBlockEntity factory) {
        for (int attempt = 0; attempt < 200 && !factory.canCommitStructure(); attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.assertTrue(factory.canCommitStructure(), "Factory output test structure did not confirm");
    }

    private static int countIron(Fixture fixture) {
        int count = 0;
        for (int slot = 0; slot < fixture.output.resources().inventory().getSlots(); slot++) {
            var stack = fixture.output.resources().inventory().getStackInSlot(slot);
            if (stack.is(Items.IRON_INGOT)) {
                count += stack.getCount();
            }
        }

        return count;
    }

    private static FactoryThreadState.Reason reason(Fixture fixture) {
        return fixture.factory.scheduler().channels().getFirst().reason();
    }

    private static void until(GameTestHelper helper, int attempts, BooleanSupplier condition, Runnable next) {
        after(helper, () -> {
            if (condition.getAsBoolean()) {
                next.run();
            } else if (attempts == 0) {
                helper.fail("Factory output lifecycle did not settle within its tick budget at tick " + helper.getTick());
            } else {
                until(helper, attempts - 1, condition, next);
            }
        });
    }

    private static void after(GameTestHelper helper, Runnable action) {
        helper.runAfterDelay(1, () -> {
            try {
                action.run();
            } catch (RuntimeException | AssertionError failure) {
                cleanup(helper.getLevel());
                throw failure;
            }
        });
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", path);
    }
}
