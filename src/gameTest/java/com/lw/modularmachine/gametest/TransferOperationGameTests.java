package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.appearance.ControllerAppearance;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.lifecycle.TickSubscription;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.restoreEnergy;

@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_transfer_operation")
@PrefixGameTestTemplate(false)
public final class TransferOperationGameTests {

    private static final int TRANSFER = 128;
    private static final int DURATION = 6;
    private static final int HOLD = 5;

    private TransferOperationGameTests() {}

    private enum Case {

        ONLY("only", Blocks.ANDESITE, null, 0, 0),
        RECIPE("recipe", Blocks.DIORITE, Items.DIRT, 100, 80),
        MIXED("mixed", Blocks.GRANITE, Items.DIRT, 100, 80),
        FULL("mixed", Blocks.GRANITE, Items.GOLD_INGOT, 100, 0),
        SHORT("mixed", Blocks.GRANITE, Items.QUARTZ, 0, 80),
        PRIORITY("mixed", Blocks.GRANITE, Items.COPPER_INGOT, 448, 400);

        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private final Block marker;
        private final Item ingredient;
        private final int cost;
        private final int yield;

        Case(String id, Block marker, Item ingredient, int cost, int yield) {
            machine = ResourceLocation.parse("mmcece:test_operation_" + id);
            recipe = machine.withSuffix("/" + name().toLowerCase(Locale.ROOT));
            this.marker = marker;
            this.ingredient = ingredient;
            this.cost = cost;
            this.yield = yield;
        }

        private int transfer(int advanced) {
            return switch (this) {
                case RECIPE, FULL, SHORT -> 0;
                case PRIORITY -> advanced == 0 ? TRANSFER : 0;
                case ONLY, MIXED -> TRANSFER;
            };
        }
    }

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .contains("mmcece_transfer_operation")) {
            return;
        }
        for (var mode : Case.values()) {
            if (mode.ingredient != null) {
                event.add(
                        MachineRecipeBuilder.create(mode.recipe, mode.machine, DURATION).parallelized(false)
                                .energyPerTick(mode.cost).energyOutputPerTick(mode.yield).itemInput(new ItemStack(mode.ingredient), 2)
                                .itemOutput(new ItemStack(Items.DIAMOND), 1));
            }
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void ordinaryTransfersOncePerTickWithoutRecipes(GameTestHelper helper) {
        new Scenario(helper, false, Case.ONLY).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void factoryTransfersOncePerTickWithoutRecipes(GameTestHelper helper) {
        new Scenario(helper, true, Case.ONLY).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void continuousFactoryTransferOnlyWakesAppearanceOnTransitions(GameTestHelper helper) {
        var machine = new Scenario(helper, true, Case.ONLY);
        restoreEnergy(machine.source, 31L * TRANSFER);
        var visits = new HashSet<Long>();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(Scenario.stored(machine.target) > 0, "Await first transfer"))
                .thenExecuteFor(31, () -> {
                    helper.assertTrue(machine.appearsRunning(), "Continuous transfer lost its running appearance");
                    visits.add(lastAppearanceVisit(machine.factory));
                }).thenExecute(() -> {
                    // Count the initial visit and allow the periodic 20-tick checks.
                    helper.assertTrue(visits.size() <= 3, "Continuous transfer caused " + visits.size() + " appearance visits");
                    helper.assertValueEqual(Scenario.stored(machine.target), 31L * TRANSFER, "Transfer skipped a tick");
                    helper.assertTrue(!machine.appearsRunning(), "Empty hatch left the factory running");
                    restoreEnergy(machine.source, TRANSFER);
                }).thenExecuteAfter(1, () -> {
                    helper.assertTrue(machine.appearsRunning(), "Restored transfer did not wake the appearance");
                    helper.assertValueEqual(Scenario.stored(machine.target), 32L * TRANSFER, "Transfer did not resume");
                }).thenSucceed();
    }

    // Unchanged block states hide redundant visits. Observe the existing schedule
    // without adding a counter to every production controller.
    private static long lastAppearanceVisit(FactoryControllerBlockEntity factory) {
        try {
            var services = FactoryControllerBlockEntity.class.getSuperclass().getDeclaredField("services");
            var appearance = ControllerServices.class.getDeclaredField("appearance");
            var lastVisit = TickSubscription.class.getDeclaredField("lastVisit");
            services.setAccessible(true);
            appearance.setAccessible(true);
            lastVisit.setAccessible(true);
            return lastVisit.getLong(appearance.get(services.get(factory)));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Cannot observe the controller appearance schedule", failure);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void ordinaryRunsRecipeWithoutFixedTransfer(GameTestHelper helper) {
        new Scenario(helper, false, Case.RECIPE).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void factoryRunsRecipeWithoutFixedTransfer(GameTestHelper helper) {
        new Scenario(helper, true, Case.RECIPE).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void ordinarySharesEnergyAfterLateItemInsertionAndResumes(GameTestHelper helper) {
        new Scenario(helper, false, Case.MIXED).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void factorySharesEnergyAfterLateItemInsertionAndResumes(GameTestHelper helper) {
        new Scenario(helper, true, Case.MIXED).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void ordinaryPaysRecipeDespiteFullTransferDestination(GameTestHelper helper) {
        new Scenario(helper, false, Case.FULL).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void factoryPaysRecipeDespiteFullTransferDestination(GameTestHelper helper) {
        new Scenario(helper, true, Case.FULL).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void ordinaryProducesEnergyDespiteShortTransferSource(GameTestHelper helper) {
        new Scenario(helper, false, Case.SHORT).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void factoryProducesEnergyDespiteShortTransferSource(GameTestHelper helper) {
        new Scenario(helper, true, Case.SHORT).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void ordinaryReservesBothHatchLimitsForRecipeFirst(GameTestHelper helper) {
        new Scenario(helper, false, Case.PRIORITY).start();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void factoryReservesBothHatchLimitsForRecipeFirst(GameTestHelper helper) {
        new Scenario(helper, true, Case.PRIORITY).start();
    }

    @GameTest(template = "empty16", batch = "transfer_operation_reload", timeoutTicks = 900)
    public static void bothRolesResumeTheSamePaidRunAfterResourceReload(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var machines = List.of(new Scenario(helper, false, Case.MIXED, 4), new Scenario(helper, true, Case.MIXED, 11));
        for (var machine : machines) {
            machine.input.resources().inventory().setStackInSlot(0, new ItemStack(machine.mode.ingredient, 2));
        }
        helper.startSequence().thenWaitUntil(() -> {
            machines.forEach(Scenario::pauseWhenPaid);
            helper.assertTrue(machines.stream().allMatch(machine -> machine.paid != null), "Await both running recipes");
        }).thenExecute(() -> {
            long revision = MachineRecipeService.publicationRevision(server);
            var reload = server.reloadResources(server.getPackRepository().getSelectedIds());
            helper.startSequence().thenWaitUntil(() -> helper.assertTrue(reload.isDone(), "Await resource reload"))
                    .thenExecute(() -> {
                        reload.join();
                        helper.assertTrue(MachineRecipeService.publicationRevision(server) > revision, "Missing new catalog");
                    })
                    .thenWaitUntil(() -> helper.assertTrue(machines.stream().allMatch(Scenario::formed), "Await rebuilt proofs"))
                    .thenExecute(() -> machines.forEach(Scenario::resumeAfterReload)).thenWaitUntil(() -> {
                        machines.forEach(Scenario::verifyIdentity);
                        helper.assertTrue(machines.stream().allMatch(machine -> machine.run() == null), "Await both outputs");
                    }).thenExecuteAfter(HOLD, () -> machines.forEach(Scenario::verifySettlement)).thenSucceed();
        });
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos origin;
        private final Case mode;
        private final MachineControllerBlockEntity ordinary;
        private final FactoryControllerBlockEntity factory;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity source;
        private final MachineHatchBlockEntity target;
        private long previousTick;
        private long previousSource;
        private long previousTarget;
        private int elapsed;
        private int held;
        private int progress;
        private int settled;
        private UUID paid;

        private Scenario(GameTestHelper helper, boolean useFactory, Case mode) {
            this(helper, useFactory, mode, 7);
        }

        private Scenario(GameTestHelper helper, boolean useFactory, Case mode, int x) {
            this.helper = helper;
            this.mode = mode;
            level = helper.getLevel();
            origin = helper.absolutePos(new BlockPos(x, 5, 7));
            var back = origin.south();
            input = hatch(back.west(), "item_input_bus_normal");
            output = hatch(back.east(), "item_output_bus_normal");
            source = hatch(back.west().above(), "energy_input_hatch_normal");
            target = hatch(back.east().below(), "energy_output_hatch_normal");
            level.setBlockAndUpdate(back, mode.marker.defaultBlockState());
            helper.assertTrue(
                    source.resources().energy().transferLimit() == 512 && target.resources().energy().transferLimit() == 512,
                    "Expected normal 512 FE/t hatches");
            restoreEnergy(source, mode == Case.SHORT ? TRANSFER - 1 : source.resources().energy().capacity());
            restoreEnergy(target, mode == Case.FULL ? target.resources().energy().capacity() : 0);
            if (useFactory) {
                level.setBlockAndUpdate(origin, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
                factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
                ordinary = null;
                factory.bindMachine(mode.machine);
            } else {
                level.setBlockAndUpdate(origin, MachineRegistries.CONTROLLER.get().defaultBlockState());
                ordinary = (MachineControllerBlockEntity) level.getBlockEntity(origin);
                factory = null;
                ordinary.bindMachine(mode.machine);
            }
        }

        private MachineHatchBlockEntity hatch(BlockPos pos, String type) {
            level.setBlockAndUpdate(pos, MachineRegistries.HATCHES.get(type).get().defaultBlockState());
            return (MachineHatchBlockEntity) level.getBlockEntity(pos);
        }

        private FrozenRecipeRun run() {
            return (factory == null ? ordinary.runningRecipe() : factory.run("main")).orElse(null);
        }

        private boolean formed() {
            return factory == null ? ordinary.canCommitStructure() : factory.canCommitStructure();
        }

        private boolean appearsRunning() {
            return level.getBlockState(origin).getValue(ControllerAppearance.APPEARANCE) == ControllerAppearanceState.RUNNING;
        }

        private void pauseWhenPaid() {
            var current = run();
            if (paid == null && current != null && current.progress() > 0 && current.progress() < DURATION) {
                paid = current.runId();
                progress = current.progress();
                remember();
                power();
            }
        }

        private void verifyIdentity() {
            var current = run();
            helper.assertTrue(current == null || paid.equals(current.runId()), "Reload replaced the paid run");
        }

        private void resumeAfterReload() {
            verifyIdentity();
            helper.assertTrue(
                    run() != null && run().progress() == progress && stored(source) == previousSource && stored(target) == previousTarget && level.getDirectSignalTo(origin) > 0,
                    "Reload advanced a paused machine");
            level.setBlockAndUpdate(origin.north(), Blocks.AIR.defaultBlockState());
        }

        private void verifySettlement() {
            var product = output.resources().inventory().getStackInSlot(0);
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).isEmpty() && product.is(Items.DIAMOND) && product.getCount() == 1,
                    "Reload duplicated or lost the product");
            long remaining = DURATION - progress;
            long transferred = previousSource - stored(source) - remaining * mode.cost;
            helper.assertTrue(transferred > 0 && transferred % TRANSFER == 0, "Missing resumed exact transfer");
            helper.assertValueEqual(
                    stored(target) - previousTarget,
                    transferred + remaining * mode.yield,
                    "Wrong net FE payment across reload");
        }

        private void power() {
            level.setBlockAndUpdate(
                    origin.north(),
                    Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE, AttachFace.WALL)
                            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                            .setValue(BlockStateProperties.POWERED, true));
            helper.assertTrue(level.getDirectSignalTo(origin) > 0, "Missing direct signal");
        }

        private void start() {
            helper.startSequence().thenWaitUntil(() -> {
                boolean ready = factory == null ? ordinary.canCommitProduction() : factory.canCommitStructure() && factory.scheduler().channel("main") != null && factory.upgrades().valid();
                helper.assertTrue(ready, "Await confirmed controller");
                if (mode.transfer(0) > 0) {
                    helper.assertTrue(stored(target) > 0, "Await transfer with no ingredients");
                }
            }).thenExecute(() -> {
                repeatTransferTick();
                remember();
                helper.runAfterDelay(1, this::sample);
            });
        }

        private static long stored(MachineHatchBlockEntity hatch) {
            return hatch.resources().energy().stored();
        }

        private void remember() {
            previousTick = level.getGameTime();
            previousSource = stored(source);
            previousTarget = stored(target);
        }

        private void repeatTransferTick() {
            if (mode != Case.ONLY) {
                return;
            }
            // Two calls in one game tick, in addition to the normal server tick, must not
            // multiply transfers.
            tickController();
            long before = stored(source);
            long after = stored(target);
            tickController();
            helper.assertTrue(stored(source) == before && stored(target) == after, "Duplicate transfer in one game tick");
        }

        private void tickController() {
            if (factory == null) {
                ordinary.serverTick();
            } else {
                factory.serverTick();
            }
        }

        private void sample() {
            elapsed++;
            helper.assertValueEqual(level.getGameTime() - previousTick, 1L, "Skipped a world tick");
            repeatTransferTick();
            int next = checkRecipe(run());
            int advance = next - progress;
            helper.assertTrue(advance == 0 || advance == 1 && held == 0, "Unexpected progress during payment or pause");
            // 448 FE in and 400 FE out leave less than 128 FE on each 512 FE/t hatch.
            // A 100/80 payment instead leaves room for the entire independent transfer.
            int fixed = held == 0 ? mode.transfer(advance) : 0;
            long debit = previousSource - stored(source);
            long credit = stored(target) - previousTarget;
            String detail = mode + " tick " + elapsed + " progress " + progress + "->" + next + " fixed " + fixed;
            helper.assertValueEqual(debit, (long) mode.cost * advance + fixed, "Input debit " + detail);
            helper.assertValueEqual(credit, (long) mode.yield * advance + fixed, "Output credit " + detail);
            boolean firstStep = advance == 1 && progress == 0;
            progress = next;
            remember();
            if (held > 0) {
                helper.assertTrue(level.getDirectSignalTo(origin) > 0, "Strong signal lost");
                if (--held == 0) {
                    level.setBlockAndUpdate(origin.north(), Blocks.AIR.defaultBlockState());
                    helper.assertTrue(level.getDirectSignalTo(origin) == 0, "Strong signal not removed");
                }
            } else if (mode == Case.ONLY && elapsed == 3 || mode == Case.MIXED && firstStep) {
                power();
                held = HOLD;
            }
            if (elapsed == 3 && mode.ingredient != null) {
                input.resources().inventory().setStackInSlot(0, new ItemStack(mode.ingredient, 2));
            }
            if (mode == Case.ONLY ? elapsed >= HOLD + 6 : settled >= 4) {
                helper.succeed();
            } else {
                helper.runAfterDelay(1, this::sample);
            }
        }

        private int checkRecipe(FrozenRecipeRun run) {
            var material = input.resources().inventory().getStackInSlot(0);
            var product = output.resources().inventory().getStackInSlot(0);
            if (run != null) {
                helper.assertTrue(
                        mode.ingredient != null && elapsed > 3 && mode.recipe.equals(run.recipeId()) && run.duration() == DURATION && run.parallelInstances() == 1,
                        "Unexpected recipe or premature start");
                if (paid == null) {
                    paid = run.runId();
                }
                helper.assertTrue(
                        paid.equals(run.runId()) && material.isEmpty() && product.isEmpty(),
                        "Paid recipe changed identity, failed to consume input or produced early");
                return run.progress();
            }
            if (paid == null) {
                boolean supplied = elapsed > 3 && mode.ingredient != null;
                helper.assertTrue(
                        supplied ? material.is(mode.ingredient) && material.getCount() == 2 : material.isEmpty(),
                        "Material changed before payment");
                helper.assertTrue(product.isEmpty(), "Product before start");
                return 0;
            }
            helper.assertTrue(
                    material.isEmpty() && product.is(Items.DIAMOND) && product.getCount() == 1,
                    "Missing or duplicated recipe output");
            settled++;
            return DURATION;
        }
    }
}
