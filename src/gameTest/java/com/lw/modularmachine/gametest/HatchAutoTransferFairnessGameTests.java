package com.lw.modularmachine.gametest;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.blockentity.mmcece.HatchTestAccess;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.BitSet;

import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

@GameTestHolder("mmcece_port_auto_io")
@PrefixGameTestTemplate(false)
public final class HatchAutoTransferFairnessGameTests {

    private static final int DIAMOND_BATCHES = 11;
    private static final int SUPPLY_PERIOD = 60;

    @GameTest(template = "empty16", timeoutTicks = 750)
    public static void periodicInputExtractionServesBothStockedChests(GameTestHelper helper) {
        checkPeriodicInput(helper, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 750)
    public static void periodicWholeInventoryConsumptionServesBothStockedChests(GameTestHelper helper) {
        checkPeriodicInput(helper, true);
    }

    private static void checkPeriodicInput(GameTestHelper helper, boolean wholeInventory) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var input = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_INPUT, "tiny", 1);
        var west = chest(helper, pos.west());
        var east = chest(helper, pos.east());
        int batches = 12;
        for (int slot = 0; slot < batches; slot++) {
            west.setItem(slot, new ItemStack(Items.IRON_INGOT, 64));
            east.setItem(slot, new ItemStack(Items.GOLD_INGOT, 64));
        }
        enableBothFaces(input);
        int[] consumed = new int[2];
        var sequence = helper.startSequence();
        for (int batch = 0; batch < batches; batch++) {
            sequence.thenExecuteAfter(SUPPLY_PERIOD, () -> {
                var stack = input.resources().inventory().getStackInSlot(0).copy();
                helper.assertTrue(stack.is(Items.IRON_INGOT) || stack.is(Items.GOLD_INGOT), "Missing a scheduled input batch");
                helper.assertValueEqual(stack.getCount(), 64, "Expected a full ingot stack");
                if (wholeInventory) {
                    replacePreparedSlot(input, 0, ItemStack.EMPTY, true);
                } else {
                    var extracted = menuSlots(input.resources()).extractItem(0, 64, false);
                    helper.assertTrue(ItemStack.matches(stack, extracted), "Did not extract the observed stack");
                }
                helper.assertTrue(input.resources().inventory().getStackInSlot(0).isEmpty(), "Input was not consumed");
                consumed[stack.is(Items.IRON_INGOT) ? 0 : 1] += stack.getCount();
            });
        }
        sequence.thenExecute(() -> {
            ModularMachine.LOGGER.info(
                    "Single-slot input with {}: consumed iron {}, gold {} in {} batches",
                    wholeInventory ? "whole-inventory commits" : "direct extractions",
                    consumed[0],
                    consumed[1],
                    batches);
            helper.assertTrue(consumed[0] > 0 && consumed[1] > 0, "One of the continuously stocked input faces starved");
            helper.assertValueEqual(consumed[0] + consumed[1], batches * 64, "Wrong total ingot consumption");
            helper.assertValueEqual(west.countItem(Items.IRON_INGOT) + consumed[0], batches * 64, "Iron was not conserved");
            helper.assertValueEqual(east.countItem(Items.GOLD_INGOT) + consumed[1], batches * 64, "Gold was not conserved");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 680)
    public static void directRestocksBesideRejectedDirtReachBothChests(GameTestHelper helper) {
        checkFilteredRestocks(helper, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 680)
    public static void wholeInventoryRestocksBesideRejectedDirtReachBothChests(GameTestHelper helper) {
        checkFilteredRestocks(helper, true);
    }

    private static void checkFilteredRestocks(GameTestHelper helper, boolean wholeInventory) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var output = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_OUTPUT, "normal", 2);
        var west = diamondChest(helper, pos.west());
        var east = diamondChest(helper, pos.east());
        if (wholeInventory) {
            replacePreparedSlot(output, 0, new ItemStack(Items.DIRT), true);
        } else {
            output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
        }
        enableBothFaces(output);
        Runnable supply = () -> {
            helper.assertTrue(
                    output.resources().inventory().getStackInSlot(1).isEmpty(),
                    "Previous diamond batch was not delivered");
            if (wholeInventory) {
                replacePreparedSlot(output, 1, new ItemStack(Items.DIAMOND), true);
            } else {
                output.resources().inventory().setStackInSlot(1, new ItemStack(Items.DIAMOND));
            }
        };
        var sequence = helper.startSequence();
        for (int batch = 0; batch < DIAMOND_BATCHES; batch++) {
            sequence.thenExecuteAfter(batch == 0 ? 0 : SUPPLY_PERIOD, supply);
        }
        sequence.thenWaitUntil(
                () -> helper.assertValueEqual(
                        west.countItem(Items.DIAMOND) + east.countItem(Items.DIAMOND),
                        DIAMOND_BATCHES + 2,
                        "Waiting for the final diamond"))
                .thenExecute(() -> {
                    int westReceived = west.countItem(Items.DIAMOND) - 1;
                    int eastReceived = east.countItem(Items.DIAMOND) - 1;
                    ModularMachine.LOGGER.info(
                            "Two-slot output with retained dirt and {}: delivered west {}, east {}",
                            wholeInventory ? "whole-inventory commits" : "direct writes",
                            westReceived,
                            eastReceived);
                    helper.assertTrue(westReceived > 0 && eastReceived > 0, "One of the diamond receivers starved");
                    helper.assertTrue(
                            ItemStack.matches(output.resources().inventory().getStackInSlot(0), new ItemStack(Items.DIRT)),
                            "Rejected dirt should remain at source");
                    helper.assertTrue(output.resources().inventory().getStackInSlot(1).isEmpty(), "Diamond remained at source");
                }).thenSucceed();
    }

    private static ChestBlockEntity diamondChest(GameTestHelper helper, BlockPos pos) {
        var chest = chest(helper, pos);
        chest.setItem(0, new ItemStack(Items.DIAMOND));
        for (int slot = 1; slot < chest.getContainerSize(); slot++) {
            chest.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        return chest;
    }

    private static void replacePreparedSlot(MachineHatchBlockEntity bus, int slot, ItemStack stack, boolean commit) {
        var inventory = bus.resources().inventory();
        var contents = NonNullList.withSize(inventory.getSlots(), ItemStack.EMPTY);
        for (int i = 0; i < contents.size(); i++) {
            contents.set(i, inventory.getStackInSlot(i).copy());
        }
        contents.set(slot, stack);
        try (var lease = bus.resources().items().acquire(bus.resources().resourceRevision())) {
            lease.replacePrepared(contents);
            lease.resolve(commit);
            lease.publish();
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void rolledBackRestockLeavesTransferOnItsIdleInterval(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var output = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_OUTPUT, "normal", 2);
        var west = diamondChest(helper, pos.west());
        var east = diamondChest(helper, pos.east());
        output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
        enableBothFaces(output);
        helper.startSequence().thenExecuteAfter(8, () -> {
            west.setItem(0, ItemStack.EMPTY);
            long revision = output.resources().resourceRevision();
            replacePreparedSlot(output, 1, new ItemStack(Items.DIAMOND), false);
            helper.assertValueEqual(
                    output.resources().resourceRevision(),
                    revision,
                    "Rollback published a new resource revision");
            helper.assertTrue(
                    output.resources().inventory().getStackInSlot(1).isEmpty(),
                    "Rolled-back diamond remained in the bus");
        }).thenExecuteAfter(12, () -> {
            helper.assertValueEqual(west.countItem(Items.DIRT), 0, "Rollback woke an idle output face");
            helper.assertValueEqual(east.countItem(Items.DIAMOND), 1, "Rolled-back diamond was transferred");
        }).thenWaitUntil(() -> helper.assertValueEqual(west.countItem(Items.DIRT), 1, "Waiting for the regular idle retry"))
                .thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 180)
    public static void replenishedFirstChestSlotDoesNotStarveSecondSlot(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var input = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_INPUT, "tiny", 1);
        var chest = chest(helper, pos.west());
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 64));
        input.resources().configuration()
                .configure(1 << Direction.WEST.get3DDataValue(), null, input.resources().configuration().groupRevision());
        helper.startSequence().thenWaitUntil(() -> {
            var stack = input.resources().inventory().getStackInSlot(0);
            helper.assertTrue(stack.is(Items.IRON_INGOT) && stack.getCount() == 64, "Waiting for the first iron stack");
        }).thenExecute(() -> {
            input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            chest.setItem(0, new ItemStack(Items.IRON_INGOT, 64));
            chest.setItem(1, new ItemStack(Items.GOLD_INGOT, 64));
            helper.onEachTick(() -> {
                if (input.resources().inventory().getStackInSlot(0).is(Items.IRON_INGOT)) {
                    input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
                    chest.setItem(0, new ItemStack(Items.IRON_INGOT, 64));
                }
            });
        }).thenWaitUntil(() -> {
            var stack = input.resources().inventory().getStackInSlot(0);
            helper.assertTrue(stack.is(Items.GOLD_INGOT) && stack.getCount() == 64, "Slot 1 starved behind replenished iron");
            helper.assertTrue(chest.getItem(1).isEmpty() && chest.getItem(0).getCount() == 64, "Incorrect chest contents");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void intermittentSingleBatchesReachBothSmallAndLargeNeighbors(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var output = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_OUTPUT, "tiny", 1);
        var west = chest(helper, pos.west());
        var east = HatchAutoTransferGameTests.configuredItemBus(helper, pos.east(), HatchKind.ITEM_INPUT, "normal", 512);
        east.resources().configuration().configure(0, null, east.resources().configuration().groupRevision());
        enableBothFaces(output);
        var sequence = helper.startSequence();
        int batches = 6;
        for (int i = 0; i < batches; i++) {
            // Leave a gap after delivery so an ongoing destination scan cannot consume a
            // second batch immediately.
            sequence.thenExecuteAfter(
                    i == 0 ? 0 : 4,
                    () -> output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND))).thenWaitUntil(
                            () -> helper
                                    .assertTrue(output.resources().inventory().getStackInSlot(0).isEmpty(), "Batch still at source"));
        }
        sequence.thenExecute(() -> {
            int westCount = west.countItem(Items.DIAMOND);
            int eastCount = 0;
            for (int slot = 0; slot < east.resources().inventory().getSlots(); slot++) {
                var stack = east.resources().inventory().getStackInSlot(slot);
                if (stack.is(Items.DIAMOND)) {
                    eastCount += stack.getCount();
                }
            }
            helper.assertValueEqual(westCount + eastCount, batches, "All supplied diamonds should reach a neighbor");
            helper.assertTrue(westCount > 0 && eastCount > 0, "Starved receiver: west " + westCount + ", east " + eastCount);
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void fastFaceMovesAgainWhileFullNeighborStillScans(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var output = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_OUTPUT, "tiny", 1);
        var west = chest(helper, pos.west());
        var full = new FullInventory();
        passiveInventory(helper, pos.east(), full);
        enableBothFaces(output);
        output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND));

        int[] firstReads = new int[1];
        long[] firstDelivery = new long[1];
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertValueEqual(west.countItem(Items.DIAMOND), 1, "First delivery to the fast face");
            helper.assertTrue(!full.readSlots.isEmpty(), "Slow face has not started scanning");
        }).thenExecute(() -> {
            firstReads[0] = full.readSlots.cardinality();
            firstDelivery[0] = level.getGameTime();
            output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND));
        }).thenWaitUntil(() -> {
            helper.assertValueEqual(west.countItem(Items.DIAMOND), 2, "Fast face waited for the slow scan");
        }).thenExecute(() -> {
            int reads = full.readSlots.cardinality();
            helper
                    .assertTrue(reads > firstReads[0] && reads < full.getSlots(), "Expected a progressing, unfinished slow scan");
            helper.assertTrue(level.getGameTime() - firstDelivery[0] <= 60, "Fast face exceeded its maximum retry interval");
            helper.assertTrue(
                    output.resources().inventory().getStackInSlot(0).isEmpty(),
                    "Second diamond remained in the source");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 680)
    public static void periodicDiamondsReachBothChests(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var output = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_OUTPUT, "tiny", 1);
        var west = chest(helper, pos.west());
        var east = chest(helper, pos.east());
        enableBothFaces(output);
        supplyPeriodicDiamonds(helper, output);
        helper.startSequence()
                .thenWaitUntil(
                        () -> helper.assertValueEqual(
                                west.countItem(Items.DIAMOND) + east.countItem(Items.DIAMOND),
                                DIAMOND_BATCHES,
                                "Waiting for all deliveries"))
                .thenExecute(() -> {
                    int westCount = west.countItem(Items.DIAMOND);
                    int eastCount = east.countItem(Items.DIAMOND);
                    ModularMachine.LOGGER.info("Periodic diamond deliveries to chests: west {}, east {}", westCount, eastCount);
                    helper.assertTrue(westCount > 0 && eastCount > 0, "A chest received none of the periodic supply");
                    helper.assertTrue(
                            output.resources().inventory().getStackInSlot(0).isEmpty(),
                            "Diamonds remained at the source");
                }).thenSucceed();
    }

    @GameTest(template = "empty16", timeoutTicks = 680)
    public static void periodicDiamondsReachBothEmptiedProcessingSlots(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var output = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_OUTPUT, "tiny", 1);
        var processor = HatchAutoTransferGameTests.configuredItemBus(helper, pos.east(), HatchKind.ITEM_INPUT, "normal", 2);
        processor.resources().configuration().configure(0, null, processor.resources().configuration().groupRevision());
        output.resources().configuration()
                .configure(1 << Direction.EAST.get3DDataValue(), null, output.resources().configuration().groupRevision());
        int[] processed = new int[2];
        helper.onEachTick(() -> {
            for (int slot = 0; slot < processed.length; slot++) {
                var consumed = menuSlots(processor.resources()).extractItem(slot, 64, false);
                if (!consumed.isEmpty()) {
                    helper.assertTrue(consumed.is(Items.DIAMOND), "Unexpected processor input");
                    processed[slot] += consumed.getCount();
                }
            }
        });
        supplyPeriodicDiamonds(helper, output);
        helper.startSequence().thenWaitUntil(
                () -> helper
                        .assertValueEqual(processed[0] + processed[1], DIAMOND_BATCHES, "Waiting for all inputs to be consumed"))
                .thenExecute(() -> {
                    ModularMachine.LOGGER.info(
                            "Periodic diamond deliveries to processing slots: slot 0 {}, slot 1 {}",
                            processed[0],
                            processed[1]);
                    helper.assertTrue(processed[0] > 0 && processed[1] > 0, "One of the two processing slots was starved");
                    helper.assertTrue(
                            output.resources().inventory().getStackInSlot(0).isEmpty(),
                            "Diamonds remained at the source");
                }).thenSucceed();
    }

    private static void supplyPeriodicDiamonds(GameTestHelper helper, MachineHatchBlockEntity output) {
        output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND));
        for (int batch = 1; batch < DIAMOND_BATCHES; batch++) {
            helper.runAfterDelay((long) batch * SUPPLY_PERIOD, () -> {
                var left = menuSlots(output.resources()).insertItem(0, new ItemStack(Items.DIAMOND), false);
                helper.assertTrue(left.isEmpty(), "Could not supply the scheduled diamond");
            });
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 50)
    public static void scanningFullNeighborShrinksToOneWritableSlot(GameTestHelper helper) {
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var output = HatchAutoTransferGameTests.configuredItemBus(helper, pos, HatchKind.ITEM_OUTPUT, "tiny", 1);
        var neighbor = new FullInventory();
        passiveInventory(helper, pos.east(), neighbor);
        output.resources().configuration()
                .configure(1 << Direction.EAST.get3DDataValue(), null, output.resources().configuration().groupRevision());
        output.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND));
        long[] shrinkTick = new long[1];
        helper.startSequence()
                .thenWaitUntil(
                        () -> helper.assertTrue(
                                neighbor.readSlots.cardinality() > 1024,
                                "Waiting for the scan to pass the first 1024-slot window"))
                .thenExecute(() -> {
                    helper.assertTrue(
                            output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND),
                            "Diamond lost during the full scan");
                    neighbor.shrunk = true;
                    shrinkTick[0] = helper.getLevel().getGameTime();
                }).thenWaitUntil(() -> {
                    long elapsed = helper.getLevel().getGameTime() - shrinkTick[0];
                    helper.assertTrue(neighbor.received == 1, "Shrunk neighbor still has no diamond after " + elapsed + " ticks");
                }).thenExecute(() -> {
                    long elapsed = helper.getLevel().getGameTime() - shrinkTick[0];
                    ModularMachine.LOGGER.info(
                            "Inventory shrank after {} distinct full slots; delivered {} diamond in {} ticks",
                            neighbor.readSlots.cardinality(),
                            neighbor.received,
                            elapsed);
                    helper.assertTrue(elapsed <= 10, "Delivery took " + elapsed + " ticks after shrink");
                    helper.assertValueEqual(neighbor.removedSlotAccesses, 0, "Accessed slots removed by the neighbor");
                    helper.assertTrue(
                            output.resources().inventory().getStackInSlot(0).isEmpty(),
                            "Diamond remained at source after delivery");
                }).thenSucceed();
    }

    private static void passiveInventory(GameTestHelper helper, BlockPos pos, IItemHandler handler) {
        var bus = HatchAutoTransferGameTests.configuredItemBus(
                helper,
                pos,
                HatchKind.ITEM_INPUT,
                "tiny",
                1,
                (location, state) -> HatchTestAccess
                        .create(location, state, (hatch, block) -> new ResourceHatchComponent(hatch, block) {

                            @Override
                            public IItemHandler itemCapability() {
                                return handler;
                            }
                        }));
        bus.resources().configuration().configure(0, null, bus.resources().configuration().groupRevision());
    }

    private static ChestBlockEntity chest(GameTestHelper helper, BlockPos pos) {
        helper.getLevel().setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
        return (ChestBlockEntity) helper.getLevel().getBlockEntity(pos);
    }

    private static void enableBothFaces(MachineHatchBlockEntity output) {
        int mask = (1 << Direction.WEST.get3DDataValue()) | (1 << Direction.EAST.get3DDataValue());
        output.resources().configuration().configure(mask, null, output.resources().configuration().groupRevision());
    }

    private static final class FullInventory implements IItemHandler {

        private final ItemStack contents = new ItemStack(Items.DIRT, 64);
        private final BitSet readSlots = new BitSet();
        private boolean shrunk;
        private int received;
        private int removedSlotAccesses;

        @Override
        public int getSlots() {
            return shrunk ? 1 : 65_536;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            if (shrunk) {
                return validSlot(slot) && received > 0 ? new ItemStack(Items.DIAMOND, received) : ItemStack.EMPTY;
            }
            readSlots.set(slot);
            return contents;
        }

        @Override
        public int getSlotLimit(int slot) {
            return validSlot(slot) ? 64 : 0;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return validSlot(slot);
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (shrunk && validSlot(slot) && received == 0 && stack.is(Items.DIAMOND)) {
                if (!simulate) {
                    received = stack.getCount();
                }
                return ItemStack.EMPTY;
            }
            return stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            validSlot(slot);
            return ItemStack.EMPTY;
        }

        private boolean validSlot(int slot) {
            if (slot < 0 || slot >= getSlots()) {
                removedSlotAccesses++;
                return false;
            }
            return true;
        }
    }
}
