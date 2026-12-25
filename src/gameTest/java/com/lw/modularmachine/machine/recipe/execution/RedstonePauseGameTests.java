package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents.Type;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.EnumSet;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.restoreEnergy;

@GameTestHolder("mmcece_redstone_pause")
@PrefixGameTestTemplate(false)
public final class RedstonePauseGameTests {

    private static final String BATCH = "redstone_pause";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_factory_parallel_paid");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_factory_parallel_paid");
    private static final int DURATION = 5;
    private static final int ENERGY = 100;
    private static final int HOLD = 20;

    private RedstonePauseGameTests() {}

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void ordinaryResumesAfterRemoval(GameTestHelper helper) {
        new Scenario(helper, false, false).exercise();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void factoryResumesAfterRemoval(GameTestHelper helper) {
        new Scenario(helper, true, false).exercise();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void ordinaryRunsWithWeakPower(GameTestHelper helper) {
        new Scenario(helper, false, true).exercise();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void factoryRunsWithWeakPower(GameTestHelper helper) {
        new Scenario(helper, true, true).exercise();
    }

    private static ResourceLocation observer(boolean factory, boolean weak) {
        return ResourceLocation
                .parse("mmcece_test:redstone_pause/" + (factory ? "factory" : "ordinary") + (weak ? "_weak" : "_off"));
    }

    @AfterBatch(batch = BATCH)
    public static void removeObservers(ServerLevel level) {
        RecipeLifecycleEvents.remove(observer(false, false));
        RecipeLifecycleEvents.remove(observer(false, true));
        RecipeLifecycleEvents.remove(observer(true, false));
        RecipeLifecycleEvents.remove(observer(true, true));
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos origin;
        private final boolean weak;
        private final FactoryControllerBlockEntity factory;
        private final MachineControllerBlockEntity ordinary;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity energy;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private String eventError;
        private int heldProgress;
        private long heldTick;

        private Scenario(GameTestHelper helper, boolean useFactory, boolean weak) {
            this.helper = helper;
            this.weak = weak;
            level = helper.getLevel();
            origin = helper.absolutePos(new BlockPos(7, 5, 7));
            input = hatch(origin.south().west(), "item_input_bus_normal");
            output = hatch(origin.south().east(), "item_output_bus_normal");
            energy = hatch(origin.south().above(), "energy_input_hatch_normal");
            restoreEnergy(energy, ENERGY);
            if (useFactory) {
                level.setBlockAndUpdate(origin, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
                factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
                ordinary = null;
                factory.bindMachine(MACHINE);
            } else {
                level.setBlockAndUpdate(origin, MachineRegistries.CONTROLLER.get().defaultBlockState());
                ordinary = (MachineControllerBlockEntity) level.getBlockEntity(origin);
                factory = null;
                ordinary.bindMachine(MACHINE);
            }
            RecipeLifecycleEvents
                    .register(observer(useFactory, weak), EnumSet.complementOf(EnumSet.of(Type.MACHINE_TICK)), this::observe);
        }

        private MachineHatchBlockEntity hatch(BlockPos pos, String type) {
            level.setBlockAndUpdate(pos, MachineRegistries.HATCHES.get(type).get().defaultBlockState());
            return (MachineHatchBlockEntity) level.getBlockEntity(pos);
        }

        private void exercise() {
            // Let the normal server scheduler perform every search, payment and output
            // commit.
            helper.startSequence().thenWaitUntil(this::ready).thenExecute(() -> {
                strong();
                input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
            }).thenExecuteAfter(HOLD, () -> {
                checkPaused();
                helper.assertTrue(run() == null, "Started under strong power");
                balances(0, 0, 0);
                release();
            }).thenWaitUntil(() -> {
                var current = run();
                helper.assertTrue(
                        current != null && current.progress() > 0 && current.progress() < DURATION,
                        "Await a paid run with remaining work");
            }).thenExecute(() -> {
                checkSignal(false);
                holdRun();
            }).thenExecuteAfter(HOLD, () -> {
                checkHeld();
                var items = output.resources().inventory();
                for (int slot = 0; slot < items.getSlots(); slot++) {
                    items.setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                }
                release();
            }).thenWaitUntil(() -> {
                var current = run();
                helper.assertTrue(current != null && current.pendingOutput(), "Await paid output pending");
            }).thenExecuteAfter(RecipeRunEngine.OUTPUT_RECHECK_TICKS + 1, () -> {
                checkSignal(false);
                helper.assertTrue(run() != null && run().pendingOutput(), "Full output lost paid run");
                holdRun();
                // Wake the output-space observer while direct power is already present.
                output.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            }).thenExecuteAfter(HOLD, () -> {
                checkHeld();
                helper.assertTrue(run().pendingOutput(), "Pending output was reset while paused");
                release();
            }).thenWaitUntil(() -> helper.assertTrue(run() == null, "Await output commit after release"))
                    .thenExecute(this::finished).thenExecuteAfter(HOLD, this::finished).thenSucceed();
        }

        private void ready() {
            boolean formed = factory == null ? ordinary.canCommitProduction() : factory.canCommitStructure() && factory.scheduler().channel("main") != null;
            helper.assertTrue(formed, "Await confirmed controller");
            var catalog = factory == null ? MachineRecipeService.catalogFor(ordinary) : MachineRecipeService
                    .catalogFor(factory);
            helper.assertTrue(
                    catalog.filter(value -> value.definition(RECIPE.toString()) != null).isPresent(),
                    "Await shared paid recipe");
        }

        private FrozenRecipeRun run() {
            return (factory == null ? ordinary.runningRecipe() : factory.run("main")).orElse(null);
        }

        private void strong() {
            level.setBlockAndUpdate(
                    origin.north(),
                    Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE, AttachFace.WALL)
                            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                            .setValue(BlockStateProperties.POWERED, true));
            checkSignal(true);
        }

        private void release() {
            level.setBlockAndUpdate(origin.north(), (weak ? Blocks.REDSTONE_BLOCK : Blocks.AIR).defaultBlockState());
            checkSignal(false);
        }

        private void checkSignal(boolean direct) {
            helper.assertTrue(
                    (level.getDirectSignalTo(origin) > 0) == direct && level.hasNeighborSignal(origin) == (direct || weak),
                    "Unexpected direct or weak signal at controller");
        }

        private void holdRun() {
            var current = run();
            heldProgress = current.progress();
            heldTick = current.lastProgressTick();
            helper.assertValueEqual(current.runId(), runId, "Paid run identity before pause");
            balances(1, heldProgress, 0);
            strong();
        }

        private void checkPaused() {
            checkSignal(true);
            helper.assertTrue(
                    factory == null ? !ordinary.canCommitProduction() : !factory.canCommitProduction(),
                    "Direct power left production enabled");
            helper.assertValueEqual(
                    level.getBlockState(origin).getValue(ControllerAppearance.APPEARANCE),
                    ControllerAppearanceState.PAUSED,
                    "Paused controller appearance");
        }

        private void checkHeld() {
            checkPaused();
            var current = run();
            helper.assertTrue(
                    current != null && current.runId().equals(runId) && current.progress() == heldProgress && current.lastProgressTick() == heldTick,
                    "Paused run advanced, disappeared or changed identity");
            balances(1, heldProgress, 0);
        }

        private void finished() {
            checkSignal(false);
            helper.assertTrue(run() == null, "Unexpected second run");
            balances(1, DURATION, 1);
        }

        private void balances(int expectedStarts, int progress, int expectedFinishes) {
            var state = factory == null ? ordinary.verificationState() : factory.verificationState();
            helper.assertValueEqual(state, VerificationState.CONFIRMED, "Signal invalidated the structure");
            helper.assertTrue(eventError == null, "Unexpected lifecycle event " + eventError);
            helper.assertValueEqual(starts, expectedStarts, "Start count");
            helper.assertValueEqual(ticks, progress, "Tick count");
            helper.assertValueEqual(finishes, expectedFinishes, "Finish count");
            var dirt = input.resources().inventory().getStackInSlot(0);
            helper.assertTrue(
                    expectedStarts == 0 ? dirt.is(Items.DIRT) && dirt.getCount() == 1 : dirt.isEmpty(),
                    "Incorrect startup payment");
            helper.assertValueEqual(energy.resources().energy().stored(), (long) ENERGY - progress, "Energy balance");
            var items = output.resources().inventory();
            int iron = 0;
            for (int slot = 0; slot < items.getSlots(); slot++) {
                var stack = items.getStackInSlot(slot);
                if (stack.is(Items.IRON_INGOT)) {
                    iron += stack.getCount();
                }
            }
            helper.assertValueEqual(iron, expectedFinishes, "Iron output count");
        }

        // Record observer faults for the GameTest sequence. Publisher callbacks isolate
        // exceptions.
        private void observe(RecipeLifecycleEvents.Context event) {
            if (!event.controllerPosition().equals(origin) || !event.machine().equals(MACHINE)) {
                return;
            }
            if (event.factory() != (factory != null) || !event.threadId().orElse("").equals(factory == null ? "" : "main")) {
                eventError = "wrong owner";
            }
            switch (event.type()) {
                case STARTED -> {
                    starts++;
                    runId = event.after().getFirst().runId();
                }
                case TICK -> ticks++;
                case FINISHED -> finishes++;
                default -> eventError = event.type().name();
            }
            var snapshots = event.type() == Type.FINISHED ? event.before() : event.after();
            if (snapshots.size() != 1 || !snapshots.getFirst().recipeId().equals(RECIPE) || !snapshots.getFirst().runId().equals(runId) || snapshots.getFirst().progress() != ticks) {
                eventError = "incorrect run or progress on " + event.type();
            }
        }
    }
}
