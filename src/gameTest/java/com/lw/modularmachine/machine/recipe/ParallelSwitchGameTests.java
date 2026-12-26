package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.gametest.HatchStorageFixtures;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Actual starts with and without a parallel controller and a physical +3
 * upgrade.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_parallel_switches")
@PrefixGameTestTemplate(false)
public final class ParallelSwitchGameTests {

    private static final String BATCH = "parallel_switches";
    private static final int TICKS = 20;
    private static final int STOCK = 24;
    private static final long ENERGY = 2000;
    private static final Map<BlockPos, Fixture> ACTIVE = new HashMap<>();

    private ParallelSwitchGameTests() {}

    private static ResourceLocation machine(boolean enabled) {
        return ResourceLocation.parse("mmcece:test_parallel_switch_" + enabled);
    }

    private static ResourceLocation recipe(boolean machine, boolean enabled) {
        return ResourceLocation.parse("mmcece:test_parallel_switch_" + machine + "/recipe_" + enabled);
    }

    private static ItemStack input(boolean enabled, int count) {
        return new ItemStack(enabled ? Items.IRON_INGOT : Items.GOLD_INGOT, count);
    }

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .contains("mmcece_parallel_switches")) {
            return;
        }
        for (boolean machine : List.of(false, true)) {
            for (boolean recipe : List.of(false, true)) {
                event.add(
                        MachineRecipeBuilder.create(recipe(machine, recipe), machine(machine), TICKS).parallelized(recipe)
                                .energyPerTick(2L).itemInput(input(recipe, 1), 2L).itemOutput(new ItemStack(Items.DIAMOND), 3L));
            }
        }
    }

    @BeforeBatch(batch = BATCH)
    public static void observeChecks(ServerLevel level) {
        var checks = new ArrayList<RecipePreparationHandlers.Handler>();
        for (boolean machine : List.of(false, true)) {
            for (boolean recipe : List.of(false, true)) {
                var id = recipe(machine, recipe);
                for (var phase : List.of(RecipePreparationEvents.Type.PRE_CHECK, RecipePreparationEvents.Type.POST_CHECK)) {
                    checks.add(
                            new RecipePreparationHandlers.Handler(
                                    id.withSuffix("/" + phase.name().toLowerCase(Locale.ROOT)),
                                    machine(machine),
                                    id,
                                    phase,
                                    false,
                                    event -> {
                                        var fixture = ACTIVE.get(event.getContext().controllerPosition());
                                        if (fixture != null && fixture.recipe.equals(id)) {
                                            fixture.checks.add(new Check(phase, event.getParallelism()));
                                            event.setParallelism(Integer.MAX_VALUE);
                                        }
                                    }));
                }
            }
        }
        RecipePreparationHandlers.install(checks);
    }

    @AfterBatch(batch = BATCH)
    public static void clearChecks(ServerLevel level) {
        ACTIVE.clear();
        RecipePreparationHandlers.install(List.of());
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void bothDisabled(GameTestHelper helper) {
        matrix(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void machineDisabled(GameTestHelper helper) {
        matrix(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void recipeDisabled(GameTestHelper helper) {
        matrix(helper, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void bothEnabled(GameTestHelper helper) {
        matrix(helper, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void twoFactoryThreadsRemainIndependent(GameTestHelper helper) {
        run(helper, List.of(new Fixture(helper, new BlockPos(7, 5, 7), false, true, true, true, 2, Integer.MAX_VALUE)));
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void threadCeilingCapsUpgradesAndHardwareBeforeCharging(GameTestHelper helper) {
        run(
                helper,
                List.of(
                        new Fixture(helper, new BlockPos(4, 5, 7), true, true, true, true, 1, 1),
                        new Fixture(helper, new BlockPos(10, 5, 7), true, true, true, true, 1, 2)));
    }

    private static void matrix(GameTestHelper helper, boolean machine, boolean recipe) {
        var fixtures = new ArrayList<Fixture>();
        for (int i = 0; i < 8; i++) {
            var pos = new BlockPos(2 + 4 * (i % 4), 5, 4 + 6 * (i / 4));
            fixtures.add(new Fixture(helper, pos, machine, recipe, (i & 1) != 0, (i & 2) != 0, i / 4, Integer.MAX_VALUE));
        }
        run(helper, fixtures);
    }

    private static void run(GameTestHelper helper, List<Fixture> fixtures) {
        helper.startSequence().thenWaitUntil(() -> fixtures.forEach(Fixture::ready))
                .thenExecute(() -> fixtures.forEach(Fixture::supply)).thenWaitUntil(() -> fixtures.forEach(Fixture::started))
                .thenExecute(() -> fixtures.forEach(Fixture::checkPaid))
                .thenWaitUntil(() -> fixtures.forEach(Fixture::finished))
                .thenExecute(() -> fixtures.forEach(Fixture::checkOutput)).thenSucceed();
    }

    private record Check(RecipePreparationEvents.Type phase, int parallelism) {}

    private static final class Fixture {

        private final GameTestHelper helper;
        private final ResourceLocation recipe;
        private final boolean recipeEnabled;
        private final int threads;
        private final int threadLimit;
        private final int sourceLimit;
        private final int capacity;
        private final int expected;
        private final UpgradeBusOwner owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity energy;
        private final UpgradeBusBlockEntity bus;
        private final List<Check> checks = new ArrayList<>();
        private final String description;

        private Fixture(GameTestHelper helper, BlockPos relative, boolean machineEnabled, boolean recipeEnabled, boolean hardware, boolean upgrade, int threads, int threadLimit) {
            this.helper = helper;
            this.recipeEnabled = recipeEnabled;
            this.threads = threads;
            this.threadLimit = threadLimit;
            recipe = recipe(machineEnabled, recipeEnabled);
            sourceLimit = upgrade ? 4 : 1;
            capacity = machineEnabled ? Math.min(threadLimit, sourceLimit + (hardware ? 3 : 0)) : 1;
            expected = recipeEnabled ? capacity : 1;
            description = recipe + " threads=" + threads + " hardware=" + hardware + " upgrade=" + upgrade + " ceiling=" + threadLimit;
            var level = helper.getLevel();
            var pos = helper.absolutePos(relative);
            var back = pos.south();
            input = hatch(level, back.west(), "item_input_bus_normal");
            output = hatch(level, back.east(), "item_output_bus_normal");
            energy = hatch(level, back.below(), "energy_input_hatch_normal");
            HatchStorageFixtures.restoreEnergy(energy, ENERGY);
            level.setBlockAndUpdate(
                    back.above(),
                    hardware ? MachineRegistries.PARALLEL_CONTROLLERS.get("parallel_controller_normal").get()
                            .defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState());
            level
                    .setBlockAndUpdate(back, MachineRegistries.UPGRADE_BUSES.get("upgrade_bus_normal").get().defaultBlockState());
            bus = (UpgradeBusBlockEntity) level.getBlockEntity(back);
            if (upgrade) {
                var stack = new ItemStack(Items.STONE);
                var data = new CompoundTag();
                data.putBoolean("mmcece:factory_upgrade", true);
                data.putInt("parallel_add", 3);
                data.putInt("energy_numerator", 2);
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
                bus.inventory().setStackInSlot(0, stack);
            }
            var machine = machine(machineEnabled);
            if (threads == 0) {
                level.setBlockAndUpdate(pos, MachineRegistries.CONTROLLER.get().defaultBlockState());
                var controller = (MachineControllerBlockEntity) level.getBlockEntity(pos);
                controller.bindMachine(machine);
                owner = controller;
            } else {
                level.setBlockAndUpdate(pos, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
                var factory = (FactoryControllerBlockEntity) level.getBlockEntity(pos);
                factory.bindMachine(machine);
                var first = new FactoryThreadPreset.Thread("first", recipe, true, 1, threadLimit).instantiate(machine);
                var second = new FactoryThreadPreset.Thread("second", recipe, true, 0, threadLimit).instantiate(machine);
                factory.threadConfiguration().replaceThreads(threads == 1 ? List.of(first) : List.of(first, second));
                owner = factory;
            }
        }

        private static MachineHatchBlockEntity hatch(ServerLevel level, BlockPos pos, String type) {
            level.setBlockAndUpdate(pos, MachineRegistries.HATCHES.get(type).get().defaultBlockState());
            return (MachineHatchBlockEntity) level.getBlockEntity(pos);
        }

        private void ready() {
            if (!owner.canCommitStructure() || !bus.isBoundTo(owner)) {
                var verification = owner instanceof MachineControllerBlockEntity ordinary ? ordinary
                        .verificationState() + "/" + ordinary.verificationFailure() :
                        ((FactoryControllerBlockEntity) owner)
                                .verificationState() + "/" + ((FactoryControllerBlockEntity) owner).verificationFailure();
                helper.fail(
                        "Await upgraded structure " + description + " at " + owner.getBlockPos() + " actual=" + owner
                                .machineId() + " verification=" + verification + " bound=" + bus.isBoundTo(owner));
            }
            if (owner instanceof MachineControllerBlockEntity machine) {
                helper.assertValueEqual(machine.upgradeSnapshot().parallelLimit(), sourceLimit, "Source " + description);
                helper.assertValueEqual(machine.parallelLimit(), capacity, "Machine limit " + description);
                var ticket = RecipeExecutionTicket.capture(machine);
                helper.assertTrue(ticket.isPresent(), "Await ticket " + description);
                helper.assertValueEqual(ticket.orElseThrow().parallelLimit(), capacity, "Captured limit " + description);
            } else if (owner instanceof FactoryControllerBlockEntity factory) {
                for (var thread : factory.scheduler().channels()) {
                    helper.assertValueEqual(thread.upgradeSnapshot().parallelLimit(), sourceLimit, "Source " + description);
                    helper.assertValueEqual(thread.parallelLimit(), sourceLimit, "Installed base " + description);
                    helper.assertValueEqual(thread.parallelIntent(), threadLimit, "Thread ceiling " + description);
                    helper.assertValueEqual(factory.effectiveParallelLimit(thread.threadId()), capacity, "Thread " + description);
                }
            }
        }

        private void supply() {
            helper.assertTrue(runs().isEmpty(), "Run started without inputs " + description);
            ACTIVE.put(owner.getBlockPos(), this);
            input.resources().inventory().setStackInSlot(0, input(recipeEnabled, STOCK));
        }

        private List<FrozenRecipeRun> runs() {
            if (owner instanceof MachineControllerBlockEntity machine) {
                return machine.runningRecipe().stream().toList();
            }
            var factory = (FactoryControllerBlockEntity) owner;
            return factory.scheduler().channels().stream()
                    .flatMap(thread -> factory.runSet(thread.threadId()).runs().stream()).toList();
        }

        private void started() {
            helper.assertTrue(runs().size() >= Math.max(1, threads), "Await paid runs " + description + " checks=" + checks);
        }

        private int total() {
            return expected * Math.max(1, threads);
        }

        private long fee() {
            return sourceLimit == 4 ? 4L : 2L;
        }

        private void checkPaid() {
            ACTIVE.remove(owner.getBlockPos());
            helper.assertTrue(
                    checks.contains(new Check(RecipePreparationEvents.Type.PRE_CHECK, expected)) && checks.contains(new Check(RecipePreparationEvents.Type.POST_CHECK, expected)) && checks.stream().allMatch(check -> check.parallelism() == expected),
                    "Unexpected pre/post checks " + description + " observed=" + checks);
            var paid = runs();
            helper.assertValueEqual(paid.size(), threads == 0 ? 1 : total(), "Paid run count " + description);
            if (owner instanceof FactoryControllerBlockEntity factory) {
                for (var thread : factory.scheduler().channels()) {
                    var threadRuns = factory.runSet(thread.threadId()).runs();
                    helper.assertValueEqual(
                            threadRuns.size(),
                            expected,
                            "Paid instances on " + thread.threadId() + " " + description);
                }
            }
            for (var run : paid) {
                var saved = FrozenRecipeRun.read(run.save(), helper.getLevel().registryAccess());
                helper.assertValueEqual(saved.recipeId(), recipe, "Recipe " + description);
                helper.assertValueEqual(saved.parallelBase(), sourceLimit, "Frozen parallel base " + description);
                helper.assertValueEqual(
                        saved.parallelInstances(),
                        threads == 0 ? expected : 1,
                        "Frozen instances " + description);
                helper.assertValueEqual(
                        saved.energyPerTick(),
                        fee() * saved.parallelInstances(),
                        "Frozen run fee " + description);
                helper.assertValueEqual(saved.duration(), TICKS, "Frozen duration " + description);
            }
            var inventory = input.resources().inventory();
            helper.assertValueEqual(inventory.getStackInSlot(0).getCount(), STOCK - 2 * total(), "Input " + description);
            // Prevent another start and remove the upgrade while the paid runs are still
            // advancing.
            inventory.setStackInSlot(0, ItemStack.EMPTY);
            bus.inventory().setStackInSlot(0, ItemStack.EMPTY);
        }

        private void finished() {
            helper.assertTrue(runs().isEmpty(), "Await completion " + description);
        }

        private void checkOutput() {
            var product = output.resources().inventory().getStackInSlot(0);
            helper.assertTrue(product.is(Items.DIAMOND), "Wrong product " + description);
            helper.assertValueEqual(product.getCount(), 3 * total(), "Product " + description);
            long spent = ENERGY - energy.resources().energy().stored();
            helper.assertValueEqual(spent, fee() * TICKS * total(), "Paid run fee changed " + description);
            ModularMachine.LOGGER.info(
                    "Parallel switches {} capacity={} pre/post={} instances={} consumed={} diamonds={} FE={}",
                    description,
                    capacity,
                    expected,
                    total(),
                    2 * total(),
                    product.getCount(),
                    spent);
        }
    }
}
