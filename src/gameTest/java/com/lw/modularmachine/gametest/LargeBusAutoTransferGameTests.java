package com.lw.modularmachine.gametest;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.blockentity.mmcece.HatchTestAccess;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

@GameTestHolder("mmcece_port_auto_io")
@PrefixGameTestTemplate(false)
public final class LargeBusAutoTransferGameTests {

    private static final int SLOTS = 1024;
    private static final int LAST = SLOTS - 1;
    private static final int MAX_PROBES_PER_TICK = 256;

    @GameTest(template = "empty16")
    public static void batchStopsWhenNeighborWithdrawsItsCapability(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = bus(helper, pos, HatchKind.ITEM_OUTPUT, false, 2);
        var target = bus(helper, pos.east(), HatchKind.ITEM_INPUT, true, 2);
        target.disconnectOnInsert = true;
        source.inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 64));
        source.inventory().setStackInSlot(1, new ItemStack(Items.DIAMOND, 64));
        source.configuration().setAutoIoEnabled(Direction.EAST, true);
        source.autoTransfer().tick(helper.getLevel(), source.hatch);
        helper.assertTrue(
                source.inventory().getStackInSlot(0).isEmpty() && target.inventory().getStackInSlot(0).getCount() == 64,
                "The first stack must be delivered");
        helper.assertTrue(
                source.inventory().getStackInSlot(1).getCount() == 64 && target.inventory().getStackInSlot(1).isEmpty(),
                "The second stack must stay at source once the neighbor disconnects");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void inputFindsMatchingLastSourceAndDestination(GameTestHelper helper) {
        checkLastSlots(helper, true, 64, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void outputFindsMatchingLastSourceAndDestination(GameTestHelper helper) {
        checkLastSlots(helper, false, 64, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void inputSkipsPartialIncompatibleDestinations(GameTestHelper helper) {
        checkLastSlots(helper, true, 63, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void outputSkipsPartialIncompatibleDestinations(GameTestHelper helper) {
        checkLastSlots(helper, false, 63, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void inputFindsChangedLastSlots(GameTestHelper helper) {
        checkLastSlots(helper, true, 64, true);
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void outputFindsChangedLastSlots(GameTestHelper helper) {
        checkLastSlots(helper, false, 64, true);
    }

    @GameTest(template = "empty16", timeoutTicks = 240)
    public static void replenishedLastSlotFeedsMekanismBinBeyondOneStack(GameTestHelper helper) {
        if (!Mods.MEKANISM.isLoaded()) {
            helper.succeed();
            return;
        }
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = bus(helper, pos, HatchKind.ITEM_OUTPUT, false, SLOTS);
        var bin = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("mekanism:basic_bin")).orElseThrow();
        level.setBlockAndUpdate(pos.below(), bin.defaultBlockState());
        var handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos.below(), Direction.UP);
        helper.assertTrue(
                handler != null && handler.getSlots() == 1 && handler.getSlotLimit(0) > 64,
                "Expected a high-capacity Mekanism Bin");
        var fullStack = new ItemStack(Items.DIAMOND, 64);
        helper.assertTrue(handler.insertItem(0, fullStack.copy(), false).isEmpty(), "Failed to prime the Bin");
        source.inventory().setStackInSlot(LAST, fullStack.copy());
        source.configuration().setAutoIoEnabled(Direction.DOWN, true);
        long start = level.getGameTime();
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertValueEqual(handler.getStackInSlot(0).getCount(), 128, "First delivery to the primed Bin");
            helper.assertTrue(source.inventory().getStackInSlot(LAST).isEmpty(), "First source stack not consumed");
        }).thenExecute(() -> {
            ModularMachine.LOGGER
                    .info("Primed Mekanism Bin received its first delivery at tick {}", level.getGameTime() - start);
            source.inventory().setStackInSlot(LAST, fullStack.copy());
        }).thenWaitUntil(() -> {
            helper.assertValueEqual(
                    handler.getStackInSlot(0).getCount(),
                    192,
                    "Waiting for the next delivery from the replenished slot");
            helper.assertTrue(source.inventory().getStackInSlot(LAST).isEmpty(), "Second source stack not consumed");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 50)
    public static void changingNeighborSlotCountDoesNotStarveSingleSlotInput(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = largeBus(helper, pos, HatchKind.ITEM_OUTPUT, true);
        var target = bus(helper, pos.east(), HatchKind.ITEM_INPUT, false, 1);
        source.variableSlots = true;
        source.inventory().setStackInSlot(LAST - 1, new ItemStack(Items.DIAMOND, 17));
        long start = helper.getLevel().getGameTime();
        target.configuration().setAutoIoEnabled(Direction.WEST, true);
        helper.succeedWhen(() -> {
            var stack = target.inventory().getStackInSlot(0);
            helper.assertTrue(stack.is(Items.DIAMOND) && stack.getCount() == 17, "Waiting for the last stable slot");
            for (int slot = 0; slot < SLOTS; slot++) {
                helper.assertTrue(source.inventory().getStackInSlot(slot).isEmpty(), "Remaining source item at " + slot);
            }
            helper.assertTrue(source.sawReducedSize && source.sawFullSize, "Expected both neighbor sizes during the search");
            checkBoundedWork(helper, source.peak, "Simulated source extractions");
            ModularMachine.LOGGER.info(
                    "Resizing inventory delivered from slot {} at tick {}",
                    LAST - 1,
                    helper.getLevel().getGameTime() - start);
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void inputFindsSourceTailVisibleOnlyOnAlternateTicks(GameTestHelper helper) {
        checkIntermittentTail(helper, true, LAST, 1, 1023, 1024);
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void outputFindsTargetTailVisibleOnlyOnAlternateTicks(GameTestHelper helper) {
        checkIntermittentTail(helper, false, LAST, 1, 1023, 1024);
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void inputFindsSourceTailAfterTwoGrowthSteps(GameTestHelper helper) {
        checkIntermittentTail(helper, true, LAST, 1, 1021, 1022, 1024, 1022);
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void outputFindsTargetTailAfterTwoGrowthSteps(GameTestHelper helper) {
        checkIntermittentTail(helper, false, LAST, 1, 1021, 1022, 1024, 1022);
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void inputFindsIntermittentSourceTailWithSecondTargetSlot(GameTestHelper helper) {
        checkIntermittentTail(helper, true, LAST - 1, 2, 1020, 1022, 1024, 1022);
    }

    private static void checkIntermittentTail(GameTestHelper helper, boolean pull, int trackedSlot, int localSlots, int... sizes) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = bus(helper, pos, HatchKind.ITEM_OUTPUT, pull, pull ? SLOTS : localSlots);
        var target = bus(helper, pos.east(), HatchKind.ITEM_INPUT, !pull, pull ? localSlots : SLOTS);
        int sourceSlot = pull ? trackedSlot : 0;
        int targetSlot = pull ? localSlots - 1 : trackedSlot;
        source.inventory().setStackInSlot(sourceSlot, new ItemStack(Items.DIAMOND, 17));
        for (int slot = 0; slot < targetSlot; slot++) {
            target.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        var peer = (pull ? source : target);
        var active = pull ? target : source;
        long start = level.getGameTime();
        peer.variableSlots = true;
        peer.variableSlotsStart = start;
        peer.slotCounts = sizes;
        peer.trackedSlot = trackedSlot;
        active.configuration().setAutoIoEnabled(pull ? Direction.WEST : Direction.EAST, true);
        active.autoTransfer().tick(level, active.hatch);
        helper.assertValueEqual(peer.firstReportedSize, sizes[0], "First live slot count");
        helper.assertTrue(
                peer.firstReportedSize <= trackedSlot && peer.observedOpenTicks == 0,
                "First scan must start with the tracked slot hidden");
        helper.startSequence().thenWaitUntil(() -> {
            var result = target.inventory().getStackInSlot(targetSlot);
            helper.assertTrue(
                    result.is(Items.DIAMOND) && result.getCount() == 17,
                    "Waiting for 17 diamonds through slot " + trackedSlot + "; observed open ticks=" + peer.observedOpenTicks + ", successful simulations=" + peer.tailSimulations + ", executions=" + peer.tailExecutions);
        }).thenExecute(() -> {
            helper
                    .assertTrue(source.inventory().getStackInSlot(sourceSlot).isEmpty(), "Source retained transferred diamonds");
            helper.assertTrue(
                    peer.observedOpenTicks > 0 && peer.tailSimulations > 0,
                    "Expected a simulation on the visible slot");
            helper.assertValueEqual(peer.tailExecutions, 1, "Executions on slot " + trackedSlot);
            helper.assertTrue(
                    peer.firstTailSimulation >= start && peer.tailDelivery >= peer.firstTailSimulation,
                    "Delivery must follow simulation on the expanded tail");
            helper.assertTrue(trackedSlot < peer.visibleSlots(peer.tailDelivery), "Tracked slot hidden at delivery");
            for (int slot = 0; slot < source.inventory().getSlots(); slot++) {
                helper.assertTrue(source.inventory().getStackInSlot(slot).isEmpty(), "Changed source slot " + slot);
            }
            for (int slot = 0; slot < targetSlot; slot++) {
                var stored = target.inventory().getStackInSlot(slot);
                helper.assertTrue(stored.is(Items.COBBLESTONE) && stored.getCount() == 64, "Changed full target slot " + slot);
            }
            ModularMachine.LOGGER.info(
                    "Intermittent slot {} {} starting at {} slots: {} observed open ticks, {} simulations (first at tick {}), {} executions, first delivery at tick {}",
                    trackedSlot,
                    pull ? "pull" : "push",
                    sizes[0],
                    peer.observedOpenTicks,
                    peer.tailSimulations,
                    peer.firstTailSimulation - start,
                    peer.tailExecutions,
                    peer.tailDelivery - start);
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void rejectedPartialDestinationFallsBackToFilteredEmptySlot(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = largeBus(helper, pos, HatchKind.ITEM_OUTPUT, false);
        var target = largeBus(helper, pos.east(), HatchKind.ITEM_INPUT, true);
        target.filteredDestination = true;
        for (int slot = 0; slot < LAST; slot++) {
            source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
            target.inventory().setStackInSlot(slot, new ItemStack(Items.DIRT, 64));
        }
        source.inventory().setStackInSlot(LAST, new ItemStack(Items.DIAMOND, 64));
        target.inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 32));
        long start = helper.getLevel().getGameTime();
        source.configuration().setAutoIoEnabled(Direction.EAST, true);
        helper.startSequence().thenWaitUntil(() -> {
            var stack = target.inventory().getStackInSlot(LAST);
            helper.assertTrue(stack.is(Items.DIAMOND) && stack.getCount() == 64, "Waiting for the filtered empty slot");
        }).thenExecute(() -> {
            helper.assertTrue(source.inventory().getStackInSlot(LAST).isEmpty(), "Source retained transferred diamonds");
            var locked = target.inventory().getStackInSlot(0);
            helper.assertTrue(locked.is(Items.DIAMOND) && locked.getCount() == 32, "Extraction-only slot changed");
            for (int slot = 0; slot < LAST; slot++) {
                var from = source.inventory().getStackInSlot(slot);
                helper.assertTrue(from.is(Items.COBBLESTONE) && from.getCount() == 64, "Changed source slot " + slot);
                if (slot > 0) {
                    var to = target.inventory().getStackInSlot(slot);
                    helper.assertTrue(to.is(Items.DIRT) && to.getCount() == 64, "Changed destination slot " + slot);
                }
            }
            checkBoundedWork(helper, target.peak, "Destination slot reads");
            ModularMachine.LOGGER.info("Read-only partial slot bypassed at tick {}", helper.getLevel().getGameTime() - start);
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void fullPearlStackDoesNotHideLastPartialStack(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = largeBus(helper, pos, HatchKind.ITEM_OUTPUT, true);
        var target = largeBus(helper, pos.east(), HatchKind.ITEM_INPUT, true);
        for (int slot = 0; slot < LAST; slot++) {
            source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
            target.inventory().setStackInSlot(slot, new ItemStack(Items.DIRT, 64));
        }
        source.inventory().setStackInSlot(LAST, new ItemStack(Items.ENDER_PEARL, 16));
        target.inventory().setStackInSlot(0, new ItemStack(Items.ENDER_PEARL, 16));
        target.inventory().setStackInSlot(LAST, new ItemStack(Items.ENDER_PEARL, 15));
        long start = helper.getLevel().getGameTime();
        source.configuration().setAutoIoEnabled(Direction.EAST, true);
        helper.startSequence().thenWaitUntil(() -> {
            var last = target.inventory().getStackInSlot(LAST);
            helper
                    .assertTrue(last.is(Items.ENDER_PEARL) && last.getCount() == 16, "Waiting for the last partial pearl stack");
        }).thenExecute(() -> {
            var left = source.inventory().getStackInSlot(LAST);
            var full = target.inventory().getStackInSlot(0);
            helper.assertTrue(left.is(Items.ENDER_PEARL) && left.getCount() == 15, "Output must pay exactly one pearl");
            helper.assertTrue(full.is(Items.ENDER_PEARL) && full.getCount() == 16, "Full first pearl stack changed");
            for (int slot = 0; slot < LAST; slot++) {
                var from = source.inventory().getStackInSlot(slot);
                helper.assertTrue(from.is(Items.COBBLESTONE) && from.getCount() == 64, "Changed source slot " + slot);
                if (slot > 0) {
                    var to = target.inventory().getStackInSlot(slot);
                    helper.assertTrue(to.is(Items.DIRT) && to.getCount() == 64, "Changed destination slot " + slot);
                }
            }
            checkProbePeaks(helper, source, target, start, "Last partial pearl stack", 300);
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void lastFilteredEmptySlotAcceptsOnlyLastSourceItem(GameTestHelper helper) {
        int slots = 128;
        int last = slots - 1;
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = bus(helper, pos, HatchKind.ITEM_OUTPUT, true, slots);
        var target = bus(helper, pos.east(), HatchKind.ITEM_INPUT, true, slots);
        target.filteredDestination = true;
        for (int slot = 0; slot < last; slot++) {
            source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        source.inventory().setStackInSlot(last, new ItemStack(Items.DIAMOND, 64));
        long start = helper.getLevel().getGameTime();
        source.configuration().setAutoIoEnabled(Direction.EAST, true);
        helper.startSequence().thenWaitUntil(() -> {
            var result = target.inventory().getStackInSlot(last);
            helper
                    .assertTrue(result.is(Items.DIAMOND) && result.getCount() == 64, "Waiting for the last filtered empty slot");
        }).thenExecute(() -> {
            helper.assertTrue(source.inventory().getStackInSlot(last).isEmpty(), "Source retained its diamonds");
            for (int slot = 0; slot < last; slot++) {
                var from = source.inventory().getStackInSlot(slot);
                helper.assertTrue(from.is(Items.COBBLESTONE) && from.getCount() == 64, "Changed source slot " + slot);
                helper.assertTrue(target.inventory().getStackInSlot(slot).isEmpty(), "Inserted into rejected slot " + slot);
            }
            checkProbePeaks(helper, source, target, start, "Last diamond-only empty slot", 100);
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 70)
    public static void alternatingStackCountsKeepIndependentRejectedPrefixes(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = largeBus(helper, pos, HatchKind.ITEM_OUTPUT, false);
        var target = largeBus(helper, pos.east(), HatchKind.ITEM_INPUT, true);
        target.filteredDestination = true;
        target.acceptExactCount = true;
        for (int slot = 0; slot < LAST; slot++) {
            source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64 - slot % 2));
        }
        source.inventory().setStackInSlot(LAST, new ItemStack(Items.DIAMOND, 64));
        source.configuration().setAutoIoEnabled(Direction.EAST, true);
        helper.startSequence().thenWaitUntil(() -> {
            var delivery = target.inventory().getStackInSlot(LAST);
            helper.assertTrue(delivery.is(Items.DIAMOND) && delivery.getCount() == 64, "Waiting for tail diamonds");
        }).thenExecute(() -> {
            var exact = target.inventory().getStackInSlot(0);
            helper.assertTrue(
                    exact.is(Items.COBBLESTONE) && exact.getCount() == 63,
                    "A 64-stack rejection hid a valid 63-stack");
            helper.assertTrue(source.inventory().getStackInSlot(1).isEmpty(), "Accepted 63-stack was not paid");
            helper.assertTrue(source.inventory().getStackInSlot(LAST).isEmpty(), "Accepted diamonds were not paid");
            for (int slot = 0; slot < LAST; slot++) {
                if (slot != 1) {
                    var stack = source.inventory().getStackInSlot(slot);
                    helper.assertTrue(
                            stack.is(Items.COBBLESTONE) && stack.getCount() == 64 - slot % 2,
                            "Changed source slot " + slot);
                }
                if (slot > 0) {
                    helper.assertTrue(target.inventory().getStackInSlot(slot).isEmpty(), "Filtered slot received items: " + slot);
                }
            }
            helper.assertTrue(
                    target.totalSimulatedInserts < 4 * SLOTS,
                    "Repeated rejected prefixes: " + target.totalSimulatedInserts);
            checkBoundedWork(helper, target.peakSimulatedInserts, "Simulated destination inserts");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 25)
    public static void rejectedDamagedToolsYieldToDiamondsInLastSourceSlot(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = largeBus(helper, pos, HatchKind.ITEM_OUTPUT, true);
        var target = largeBus(helper, pos.east(), HatchKind.ITEM_INPUT, true);
        target.filteredDestination = true;
        target.diamondSlot = 0;
        for (int slot = 0; slot < LAST; slot++) {
            var tool = new ItemStack(Items.DIAMOND_PICKAXE);
            tool.setDamageValue(slot);
            source.inventory().setStackInSlot(slot, tool);
        }
        source.inventory().setStackInSlot(LAST, new ItemStack(Items.DIAMOND, 64));
        long start = helper.getLevel().getGameTime();
        source.configuration().setAutoIoEnabled(Direction.EAST, true);
        helper.startSequence().thenWaitUntil(() -> {
            var stack = target.inventory().getStackInSlot(0);
            helper.assertTrue(stack.is(Items.DIAMOND) && stack.getCount() == 64, "Waiting for the last source slot");
        }).thenExecute(() -> {
            helper.assertTrue(source.inventory().getStackInSlot(LAST).isEmpty(), "Source retained delivered diamonds");
            for (int slot = 0; slot < LAST; slot++) {
                var tool = source.inventory().getStackInSlot(slot);
                helper.assertTrue(
                        tool.is(Items.DIAMOND_PICKAXE) && tool.getCount() == 1 && tool.getDamageValue() == slot,
                        "Changed tool in source slot " + slot);
                helper.assertTrue(target.inventory().getStackInSlot(slot + 1).isEmpty(), "Occupied a filtered slot");
            }
            checkProbePeaks(helper, source, target, start, "Distinct damaged tools ahead of tail diamonds", 25);
        }).thenSucceed();
    }

    @GameTest(template = "empty16")
    public static void mismatchedExtractionStopsOnlyItsFaceAfterCompensation(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var target = bus(helper, pos, HatchKind.ITEM_INPUT, false, 4);
        var changing = bus(helper, pos.below(), HatchKind.ITEM_OUTPUT, true, 4);
        var stable = bus(helper, pos.east(), HatchKind.ITEM_OUTPUT, false, 1);
        changing.offerDifferentItem = true;
        for (int slot = 0; slot < 4; slot++) {
            changing.inventory().setStackInSlot(slot, new ItemStack(Items.EMERALD, 16));
        }
        stable.inventory().setStackInSlot(0, new ItemStack(Items.GOLD_INGOT, 8));
        target.configuration().setAutoIoEnabled(Direction.DOWN, true);
        target.configuration().setAutoIoEnabled(Direction.EAST, true);
        target.autoTransfer().tick(helper.getLevel(), target.hatch);
        helper.assertTrue(changing.inventory().getStackInSlot(0).isEmpty(), "Expected one real extraction");
        for (int slot = 1; slot < 4; slot++) {
            var stack = changing.inventory().getStackInSlot(slot);
            helper.assertTrue(stack.is(Items.EMERALD) && stack.getCount() == 16, "Repeated extraction from slot " + slot);
            helper.assertTrue(target.inventory().getStackInSlot(slot).isEmpty(), "Unexpected destination stack " + slot);
        }
        int dropped = helper.getLevel()
                .getEntitiesOfClass(
                        ItemEntity.class,
                        new AABB(pos.below()).inflate(0.5),
                        entity -> entity.getItem().is(Items.EMERALD))
                .stream().mapToInt(entity -> entity.getItem().getCount()).sum();
        helper.assertValueEqual(dropped, 16, "Returned emeralds in the world");
        var delivery = target.inventory().getStackInSlot(0);
        helper.assertTrue(delivery.is(Items.GOLD_INGOT) && delivery.getCount() == 8, "Other face stopped");
        helper.assertTrue(stable.inventory().getStackInSlot(0).isEmpty(), "Other face duplicated its stack");
        helper.succeed();
    }

    private static void checkProbePeaks(GameTestHelper helper, CountingBus source, CountingBus target, long start, String name, int limit) {
        long elapsed = helper.getLevel().getGameTime() - start;
        ModularMachine.LOGGER.info(
                "{} first transfer at tick {}, peak source probes/tick {}, peak destination reads/tick {}, peak simulated inserts/tick {}",
                name,
                elapsed,
                source.peak,
                target.peak,
                target.peakSimulatedInserts);
        helper.assertTrue(elapsed < limit, "First transfer took " + elapsed + " ticks");
        checkBoundedWork(helper, source.peak, "Simulated source extractions");
        checkBoundedWork(helper, target.peak, "Destination slot reads");
        checkBoundedWork(helper, target.peakSimulatedInserts, "Simulated destination inserts");
    }

    private static void checkBoundedWork(GameTestHelper helper, int peak, String operation) {
        helper.assertTrue(peak > 0 && peak <= MAX_PROBES_PER_TICK, operation + " in one tick: " + peak);
    }

    private static void checkLastSlots(GameTestHelper helper, boolean pull, int otherCount, boolean changeDuringScan) {
        var pos = helper.absolutePos(new BlockPos(4, 4, 4));
        var source = largeBus(helper, pos, HatchKind.ITEM_OUTPUT, pull);
        var target = largeBus(helper, pos.east(), HatchKind.ITEM_INPUT, !pull || changeDuringScan);
        var peer = (pull ? source : target);
        for (int slot = 0; slot < LAST; slot++) {
            source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
            target.inventory().setStackInSlot(slot, new ItemStack(Items.DIRT, otherCount));
        }
        source.inventory().setStackInSlot(LAST, new ItemStack(Items.DIAMOND, 64));
        target.inventory().setStackInSlot(LAST, new ItemStack(changeDuringScan ? Items.AMETHYST_SHARD : Items.DIAMOND, 63));
        var active = pull ? target : source;
        long start = helper.getLevel().getGameTime();
        active.configuration().setAutoIoEnabled(pull ? Direction.WEST : Direction.EAST, true);
        var sequence = helper.startSequence();
        if (changeDuringScan) {
            var observedTarget = target;
            sequence.thenWaitUntil(() -> {
                helper.assertTrue(observedTarget.sawLastDestination, "Waiting for the old destination stack to be indexed");
            }).thenExecute(() -> {
                helper.assertValueEqual(source.inventory().getStackInSlot(LAST).getCount(), 64, "Source before the last match");
                helper.assertValueEqual(
                        target.inventory().getStackInSlot(LAST).getCount(),
                        63,
                        "Destination before the last match");
                source.inventory().setStackInSlot(LAST, new ItemStack(Items.EMERALD, 64));
                target.inventory().setStackInSlot(LAST, new ItemStack(Items.EMERALD, 63));
            });
        }
        sequence.thenWaitUntil(() -> {
            var expected = changeDuringScan ? Items.EMERALD : Items.DIAMOND;
            var from = source.inventory().getStackInSlot(LAST);
            var to = target.inventory().getStackInSlot(LAST);
            helper.assertTrue(
                    from.is(expected) && from.getCount() == 63 && to.is(expected) && to.getCount() == 64,
                    "Waiting for the current last-slot items to transfer");
        }).thenExecute(() -> {
            ModularMachine.LOGGER.info(
                    "1024-slot {} (other stacks {}, changed during scan {}): first transfer at tick {}, peak observed neighbor probes/tick {}",
                    pull ? "pull" : "push",
                    otherCount,
                    changeDuringScan,
                    helper.getLevel().getGameTime() - start,
                    peer.peak);
            checkBoundedWork(helper, peer.peak, "Neighbor slot probes");
            for (int slot = 0; slot < LAST; slot++) {
                var from = source.inventory().getStackInSlot(slot);
                var to = target.inventory().getStackInSlot(slot);
                helper.assertTrue(
                        from.is(Items.COBBLESTONE) && from.getCount() == 64 && to.is(Items.DIRT) && to.getCount() == otherCount,
                        "Unrelated occupied slot changed: " + slot);
            }
        }).thenSucceed();
    }

    private static CountingBus largeBus(GameTestHelper helper, BlockPos pos, HatchKind kind, boolean count) {
        return bus(helper, pos, kind, count, SLOTS);
    }

    private static CountingBus bus(GameTestHelper helper, BlockPos pos, HatchKind kind, boolean count, int slots) {
        var bus = HatchAutoTransferGameTests.configuredItemBus(
                helper,
                pos,
                kind,
                "normal",
                slots,
                (location, state) -> HatchTestAccess
                        .create(location, state, (hatch, block) -> new CountingBus(hatch, block, count)));
        helper.assertTrue(
                bus.resources().configuration().configure(0, null, bus.resources().configuration().groupRevision()),
                "Could not isolate the test bus");
        return (CountingBus) bus.resources();
    }

    private static final class CountingBus extends ResourceHatchComponent {

        private boolean disconnectOnInsert, disconnected;
        private boolean variableSlots, sawReducedSize, sawFullSize;
        private long variableSlotsStart, firstTailSimulation = -1, tailDelivery = -1;
        private int[] slotCounts = { 1023, 1024 };
        private int trackedSlot = LAST;
        private int firstReportedSize = -1, observedOpenTicks;
        private long lastObservedOpen = -1;
        private int tailSimulations, tailExecutions;
        private boolean filteredDestination, acceptExactCount, offerDifferentItem;
        private int diamondSlot = -1;
        private boolean sawLastDestination;
        private long tick = Long.MIN_VALUE;
        private int probes;
        private int peak;
        private int simulatedInserts;
        private int totalSimulatedInserts;
        private int peakSimulatedInserts;
        private final IItemHandler observed;
        private final MachineHatchBlockEntity hatch;

        CountingBus(MachineHatchBlockEntity hatch, BlockState state, boolean count) {
            super(hatch, state);
            this.hatch = hatch;
            var storage = super.itemCapability();
            if (!count) {
                observed = storage;
                return;
            }
            observed = new IItemHandler() {

                @Override
                public int getSlots() {
                    if (variableSlots) {
                        long now = hatch.getLevel().getGameTime();
                        int size = visibleSlots(now);
                        if (firstReportedSize < 0) {
                            firstReportedSize = size;
                        }
                        boolean large = size == SLOTS;
                        if (trackedSlot < size && lastObservedOpen != now) {
                            observedOpenTicks++;
                            lastObservedOpen = now;
                        }
                        sawReducedSize |= !large;
                        sawFullSize |= large;
                        return size;
                    }
                    return storage.getSlots();
                }

                @Override
                public ItemStack getStackInSlot(int slot) {
                    requireVisible(slot);
                    if (kind().isInput()) {
                        sawLastDestination |= slot == LAST;
                        probe();
                    }
                    return storage.getStackInSlot(slot);
                }

                @Override
                public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
                    requireVisible(slot);
                    if (simulate && kind().isInput()) {
                        resetTickCounters();
                        peakSimulatedInserts = Math.max(peakSimulatedInserts, ++simulatedInserts);
                        totalSimulatedInserts++;
                    }
                    if (!accepts(slot, stack)) {
                        return stack;
                    }
                    var remainder = storage.insertItem(slot, stack, simulate);
                    recordTailTransfer(slot, simulate, remainder.getCount() < stack.getCount());
                    if (disconnectOnInsert && !simulate && remainder.getCount() < stack.getCount()) {
                        disconnected = true;
                        hatch.getLevel().invalidateCapabilities(hatch.getBlockPos());
                    }
                    return remainder;
                }

                @Override
                public ItemStack extractItem(int slot, int amount, boolean simulate) {
                    requireVisible(slot);
                    if (simulate && !kind().isInput()) {
                        probe();
                    }
                    var extracted = storage.extractItem(slot, amount, simulate);
                    recordTailTransfer(slot, simulate, !extracted.isEmpty());
                    return offerDifferentItem && simulate && !extracted.isEmpty() ? new ItemStack(Items.DIAMOND, extracted.getCount()) : extracted;
                }

                @Override
                public int getSlotLimit(int slot) {
                    requireVisible(slot);
                    return storage.getSlotLimit(slot);
                }

                @Override
                public boolean isItemValid(int slot, ItemStack stack) {
                    requireVisible(slot);
                    return accepts(slot, stack) && storage.isItemValid(slot, stack);
                }

                private void requireVisible(int slot) {
                    if (variableSlots && (slot < 0 || slot >= getSlots())) {
                        throw new AssertionError(
                                "Accessed hidden neighbor slot " + slot + " at tick " + (hatch.getLevel()
                                        .getGameTime() - variableSlotsStart));
                    }
                }

                private void recordTailTransfer(int slot, boolean simulate, boolean transferred) {
                    if (!variableSlots || slot != trackedSlot || !transferred) {
                        return;
                    }
                    long now = hatch.getLevel().getGameTime();
                    if (simulate) {
                        tailSimulations++;
                        if (firstTailSimulation < 0) {
                            firstTailSimulation = now;
                        }
                    } else {
                        tailExecutions++;
                        if (tailDelivery < 0) {
                            tailDelivery = now;
                        }
                    }
                }

                private boolean accepts(int slot, ItemStack stack) {
                    int acceptingSlot = diamondSlot < 0 ? storage.getSlots() - 1 : diamondSlot;
                    return !filteredDestination || slot == acceptingSlot && stack.is(Items.DIAMOND) || acceptExactCount && slot == 0 && stack.is(Items.COBBLESTONE) && stack.getCount() == 63 && storage.getStackInSlot(slot).isEmpty();
                }
            };
        }

        private int visibleSlots(long now) {
            return slotCounts[(int) ((now - variableSlotsStart) % slotCounts.length)];
        }

        private void probe() {
            resetTickCounters();
            peak = Math.max(peak, ++probes);
        }

        private void resetTickCounters() {
            long now = hatch.getLevel().getGameTime();
            if (tick != now) {
                tick = now;
                probes = 0;
                simulatedInserts = 0;
            }
        }

        @Override
        public IItemHandler itemCapability() {
            return disconnected ? null : observed;
        }
    }
}
