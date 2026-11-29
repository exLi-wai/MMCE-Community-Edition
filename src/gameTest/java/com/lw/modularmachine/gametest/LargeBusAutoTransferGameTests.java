package com.lw.modularmachine.gametest;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.PortKind;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

@GameTestHolder("mmcece_port_auto_io")
@PrefixGameTestTemplate(false)
public final class LargeBusAutoTransferGameTests {
  private static final int SLOTS = 1024;
  private static final int LAST = SLOTS - 1;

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

  @GameTest(template = "empty16", timeoutTicks = 300)
  public static void inputFindsChangedLastSlots(GameTestHelper helper) {
    checkLastSlots(helper, true, 64, true);
  }

  @GameTest(template = "empty16", timeoutTicks = 300)
  public static void outputFindsChangedLastSlots(GameTestHelper helper) {
    checkLastSlots(helper, false, 64, true);
  }

  @GameTest(template = "empty16", timeoutTicks = 110)
  public static void replenishedLastSlotFeedsMekanismBinBeyondOneStack(GameTestHelper helper) {
    if (!Mods.MEKANISM.isLoaded()) {
      helper.succeed();
      return;
    }
    var level = helper.getLevel();
    var pos = helper.absolutePos(new BlockPos(4, 4, 4));
    var source = bus(helper, pos, PortKind.ITEM_OUTPUT, false, SLOTS);
    var bin = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("mekanism:basic_bin")).orElseThrow();
    level.setBlockAndUpdate(pos.below(), bin.defaultBlockState());
    var handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos.below(), Direction.UP);
    helper.assertTrue(
        handler != null && handler.getSlots() == 1 && handler.getSlotLimit(0) > 64,
        "Expected a high-capacity Mekanism Bin");
    var fullStack = new ItemStack(Items.DIAMOND, 64);
    helper.assertTrue(handler.insertItem(0, fullStack.copy(), false).isEmpty(), "Failed to prime the Bin");
    source.inventory().setStackInSlot(LAST, fullStack.copy());
    source.setAutoIoEnabled(Direction.DOWN, true);
    long start = level.getGameTime();
    helper.startSequence().thenWaitUntil(() -> {
      helper.assertValueEqual(handler.getStackInSlot(0).getCount(), 128, "First delivery to the primed Bin");
      helper.assertTrue(source.inventory().getStackInSlot(LAST).isEmpty(), "First source stack not consumed");
    }).thenExecute(() -> {
      ModularMachine.LOGGER
          .info("Primed Mekanism Bin received its first delivery at tick {}", level.getGameTime() - start);
      source.inventory().setStackInSlot(LAST, fullStack.copy());
    }).thenExecuteAfter(2, () -> {
      helper.assertValueEqual(
          handler.getStackInSlot(0).getCount(),
          192,
          "Replenished slot should feed the Bin again within two ticks");
      helper.assertTrue(source.inventory().getStackInSlot(LAST).isEmpty(), "Second source stack not consumed");
    }).thenSucceed();
  }

  @GameTest(template = "empty16", timeoutTicks = 50)
  public static void changingNeighborSlotCountDoesNotStarveSingleSlotInput(GameTestHelper helper) {
    var pos = helper.absolutePos(new BlockPos(4, 4, 4));
    var source = (CountingBus) bus(helper, pos, PortKind.ITEM_OUTPUT, true, 33);
    var target = bus(helper, pos.east(), PortKind.ITEM_INPUT, false, 1);
    source.variableSlots = true;
    source.inventory().setStackInSlot(20, new ItemStack(Items.DIAMOND, 17));
    long start = helper.getLevel().getGameTime();
    target.setAutoIoEnabled(Direction.WEST, true);
    helper.succeedWhen(() -> {
      var stack = target.inventory().getStackInSlot(0);
      helper.assertTrue(stack.is(Items.DIAMOND) && stack.getCount() == 17, "Waiting for slot 20");
      for (int slot = 0; slot < 33; slot++) {
        helper.assertTrue(source.inventory().getStackInSlot(slot).isEmpty(), "Remaining source item at " + slot);
      }
      helper.assertTrue(source.saw32 && source.saw33, "Expected both neighbor sizes during the search");
      helper.assertTrue(source.peak > 0 && source.peak <= 16, "Simulated extractions in one tick: " + source.peak);
      ModularMachine.LOGGER
          .info("Resizing inventory delivered from slot 20 at tick {}", helper.getLevel().getGameTime() - start);
    });
  }

  @GameTest(template = "empty16", timeoutTicks = 300)
  public static void rejectedPartialDestinationFallsBackToFilteredEmptySlot(GameTestHelper helper) {
    var pos = helper.absolutePos(new BlockPos(4, 4, 4));
    var source = largeBus(helper, pos, PortKind.ITEM_OUTPUT, false);
    var target = (CountingBus) largeBus(helper, pos.east(), PortKind.ITEM_INPUT, true);
    target.filteredDestination = true;
    for (int slot = 0; slot < LAST; slot++) {
      source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
      target.inventory().setStackInSlot(slot, new ItemStack(Items.DIRT, 64));
    }
    source.inventory().setStackInSlot(LAST, new ItemStack(Items.DIAMOND, 64));
    target.inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 32));
    long start = helper.getLevel().getGameTime();
    source.setAutoIoEnabled(Direction.EAST, true);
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
      helper.assertTrue(target.peak > 0 && target.peak <= 16, "Destination slot reads in a tick: " + target.peak);
      ModularMachine.LOGGER.info("Read-only partial slot bypassed at tick {}", helper.getLevel().getGameTime() - start);
    }).thenSucceed();
  }

  @GameTest(template = "empty16", timeoutTicks = 300)
  public static void fullPearlStackDoesNotHideLastPartialStack(GameTestHelper helper) {
    var pos = helper.absolutePos(new BlockPos(4, 4, 4));
    var source = (CountingBus) largeBus(helper, pos, PortKind.ITEM_OUTPUT, true);
    var target = (CountingBus) largeBus(helper, pos.east(), PortKind.ITEM_INPUT, true);
    for (int slot = 0; slot < LAST; slot++) {
      source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
      target.inventory().setStackInSlot(slot, new ItemStack(Items.DIRT, 64));
    }
    source.inventory().setStackInSlot(LAST, new ItemStack(Items.ENDER_PEARL, 16));
    target.inventory().setStackInSlot(0, new ItemStack(Items.ENDER_PEARL, 16));
    target.inventory().setStackInSlot(LAST, new ItemStack(Items.ENDER_PEARL, 15));
    long start = helper.getLevel().getGameTime();
    source.setAutoIoEnabled(Direction.EAST, true);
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
    var source = (CountingBus) bus(helper, pos, PortKind.ITEM_OUTPUT, true, slots);
    var target = (CountingBus) bus(helper, pos.east(), PortKind.ITEM_INPUT, true, slots);
    target.filteredDestination = true;
    for (int slot = 0; slot < last; slot++) {
      source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
    }
    source.inventory().setStackInSlot(last, new ItemStack(Items.DIAMOND, 64));
    long start = helper.getLevel().getGameTime();
    source.setAutoIoEnabled(Direction.EAST, true);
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
    helper.assertTrue(source.peak > 0 && source.peak <= 16, "Source probe peak: " + source.peak);
    helper.assertTrue(target.peak > 0 && target.peak <= 16, "Destination read peak: " + target.peak);
    helper.assertTrue(
        target.peakSimulatedInserts > 0 && target.peakSimulatedInserts <= 16,
        "Simulated destination insert peak: " + target.peakSimulatedInserts);
  }

  private static void checkLastSlots(GameTestHelper helper, boolean pull, int otherCount, boolean changeDuringScan) {
    var pos = helper.absolutePos(new BlockPos(4, 4, 4));
    var source = largeBus(helper, pos, PortKind.ITEM_OUTPUT, pull);
    var target = largeBus(helper, pos.east(), PortKind.ITEM_INPUT, !pull);
    var peer = (CountingBus) (pull ? source : target);
    for (int slot = 0; slot < LAST; slot++) {
      source.inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
      target.inventory().setStackInSlot(slot, new ItemStack(Items.DIRT, otherCount));
    }
    source.inventory().setStackInSlot(LAST, new ItemStack(Items.DIAMOND, 64));
    target.inventory().setStackInSlot(LAST, new ItemStack(changeDuringScan ? Items.AMETHYST_SHARD : Items.DIAMOND, 63));
    var active = pull ? target : source;
    long start = helper.getLevel().getGameTime();
    active.setAutoIoEnabled(pull ? Direction.WEST : Direction.EAST, true);
    var sequence = helper.startSequence();
    if (changeDuringScan) {
      sequence.thenExecuteAfter(80, () -> {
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
      helper.assertTrue(peer.peak > 0 && peer.peak <= 16, "Neighbor slot probes in a tick: " + peer.peak);
      for (int slot = 0; slot < LAST; slot++) {
        var from = source.inventory().getStackInSlot(slot);
        var to = target.inventory().getStackInSlot(slot);
        helper.assertTrue(
            from.is(Items.COBBLESTONE) && from.getCount() == 64 && to.is(Items.DIRT) && to.getCount() == otherCount,
            "Unrelated occupied slot changed: " + slot);
      }
    }).thenSucceed();
  }

  private static MachinePortBlockEntity largeBus(GameTestHelper helper, BlockPos pos, PortKind kind, boolean count) {
    return bus(helper, pos, kind, count, SLOTS);
  }

  private static MachinePortBlockEntity bus(GameTestHelper helper, BlockPos pos, PortKind kind, boolean count, int slots) {
    var level = helper.getLevel();
    var setting = (kind.isInput() ? MachineConfig.ITEM_INPUT_BUS_SLOTS : MachineConfig.ITEM_OUTPUT_BUS_SLOTS)
        .get("normal");
    int effective = setting.get();
    int configured = setting.getRaw();
    // The slot count is captured at construction. Restore even a pending
    // world-restart value before yielding.
    try {
      setting.set(slots);
      setting.clearCache();
      var state = MachineRegistries.PORTS.get(kind.path() + "_normal").get().defaultBlockState();
      level.setBlockAndUpdate(pos, state);
      if (count) {
        level.removeBlockEntity(pos);
        level.setBlockEntity(new CountingBus(pos, state));
      }
      var bus = (MachinePortBlockEntity) level.getBlockEntity(pos);
      helper.assertTrue(
          bus.writableItemSlots() == slots && bus.inventory().getSlots() == slots,
          "Expected " + slots + " writable slots");
      return bus;
    } finally {
      setting.set(effective);
      setting.clearCache();
      setting.get();
      setting.set(configured);
    }
  }

  private static final class CountingBus extends MachinePortBlockEntity {
    private boolean variableSlots, saw32, saw33;
    private boolean filteredDestination;
    private long tick = Long.MIN_VALUE;
    private int probes;
    private int peak;
    private int simulatedInserts;
    private int peakSimulatedInserts;
    private final IItemHandler observed;

    CountingBus(BlockPos pos, BlockState state) {
      super(pos, state);
      var storage = super.itemCapability();
      observed = new IItemHandler() {
        @Override
        public int getSlots() {
          if (variableSlots) {
            boolean large = (getLevel().getGameTime() & 1) != 0;
            saw32 |= !large;
            saw33 |= large;
            return large ? 33 : 32;
          }
          return storage.getSlots();
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
          if (kind().isInput()) {
            probe();
          }
          return storage.getStackInSlot(slot);
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
          if (simulate && kind().isInput()) {
            resetTickCounters();
            peakSimulatedInserts = Math.max(peakSimulatedInserts, ++simulatedInserts);
          }
          if (filteredDestination && (slot != storage.getSlots() - 1 || !stack.is(Items.DIAMOND))) {
            return stack;
          }
          return storage.insertItem(slot, stack, simulate);
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
          if (variableSlots && slot >= getSlots()) {
            throw new AssertionError("Probed a slot removed by the neighbor: " + slot);
          }
          if (simulate && !kind().isInput()) {
            probe();
          }
          return storage.extractItem(slot, amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
          return storage.getSlotLimit(slot);
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
          return (!filteredDestination || slot == storage.getSlots() - 1 && stack.is(Items.DIAMOND))
              && storage.isItemValid(slot, stack);
        }
      };
    }

    private void probe() {
      resetTickCounters();
      peak = Math.max(peak, ++probes);
    }

    private void resetTickCounters() {
      long now = getLevel().getGameTime();
      if (tick != now) {
        tick = now;
        probes = 0;
        simulatedInserts = 0;
      }
    }

    @Override
    public IItemHandler itemCapability() {
      return observed;
    }
  }
}
