package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.recipe.RecipeLifecyclePublisher;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import java.util.ArrayDeque;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackLinkedSet;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.ApiStatus;

/**
 * Server-ticked neighbor transfers for an ordinary port. Cursors belong to the
 * loaded port.
 */
@ApiStatus.Internal
public final class PortAutoTransfer {
  private static final Direction[] FACES = Direction.values();
  private static final int ITEM_PROBES = 16;
  private static final int FLUID_PER_VISIT = 1000;
  private long[] cursors;
  private ItemSlotSearch[] itemSearches;
  private int itemSearchMask;
  private int nextFace;
  private boolean active;

  public boolean active() {
    return active;
  }

  public void tick(ServerLevel level, MachinePortBlockEntity port) {
    int mask = port.autoIoMask();
    if (itemSearches != null && itemSearchMask != mask) {
      itemSearches = null;
    }
    if (mask == 0
        || active
        || port.isRemoved()
        || RecipeLifecyclePublisher.isDispatching()
        || port.resourceTransactionInProgress()) {
      return;
    }
    boolean energy = port.kind().resource() == ResourceType.ENERGY;
    active = true;
    try {
      int first = nextFace;
      for (int n = 0; n < FACES.length; n++) {
        int index = (first + n) % FACES.length;
        var face = FACES[index];
        if (!port.autoIoEnabled(face)) {
          continue;
        }
        if (energy && energyAvailable(port) <= 0) {
          break;
        }
        var neighbor = port.getBlockPos().relative(face);
        if (!level.hasChunkAt(neighbor)) {
          continue;
        }
        nextFace = (index + 1) % FACES.length;
        if (energy) {
          transferEnergy(level, port, neighbor, face);
          continue;
        }
        if (port.kind().resource() == ResourceType.ITEM) {
          transferItems(level, port, neighbor, face);
          return;
        }
        if (cursors == null) {
          cursors = new long[FACES.length];
        }
        cursors[index] = switch (port.kind()) {
          case FLUID_INPUT, FLUID_OUTPUT -> transferFluid(level, port, neighbor, face, cursors[index]);
          case CHEMICAL_INPUT, CHEMICAL_OUTPUT ->
            ChemicalPlatform.transferAdjacent(level, port, neighbor, face, cursors[index]);
          default -> throw new IllegalStateException("Unexpected tank port kind");
        };
        return;
      }
      if (energy) {
        nextFace = (first + 1) % FACES.length;
      }
    } finally {
      active = false;
    }
  }

  private static long energyAvailable(MachinePortBlockEntity port) {
    return port.kind().isInput() ? port.energy().receivableNow() : port.energy().extractableNow();
  }

  private static void transferEnergy(ServerLevel level, MachinePortBlockEntity port, BlockPos neighbor, Direction face) {
    var peer = level.getCapability(Capabilities.EnergyStorage.BLOCK, neighbor, face.getOpposite());
    boolean input = port.kind().isInput();
    if (peer == null || peer == port.energyCapability() || !(input ? peer.canExtract() : peer.canReceive())) {
      return;
    }
    int maximum = (int) Math.min(Integer.MAX_VALUE, energyAvailable(port));
    if (maximum == 0 || port.isRemoved() || !port.autoIoEnabled(face)) {
      return;
    }
    try (var lease = port.acquireEnergyStart(port.resourceRevision())) {
      int moved = input ? peer.extractEnergy(maximum, false) : peer.receiveEnergy(maximum, false);
      if (moved < 0 || moved > maximum || moved > 0 && !lease.transferExternalExact(moved)) {
        throw new IllegalStateException("Invalid adjacent energy transfer");
      }
      lease.resolve(true);
      lease.publish();
    }
  }

  private void transferItems(ServerLevel level, MachinePortBlockEntity port, BlockPos neighbor, Direction face) {
    var peer = level.getCapability(Capabilities.ItemHandler.BLOCK, neighbor, face.getOpposite());
    int faceIndex = face.get3DDataValue();
    if (peer == null || peer == port.itemCapability()) {
      if (itemSearches != null) {
        itemSearches[faceIndex] = null;
      }
      return;
    }
    boolean input = port.kind().isInput();
    var source = input ? peer : port.itemCapability();
    var target = input ? port.itemCapability() : peer;
    int sources = source.getSlots();
    int targets = input ? port.writableItemSlots() : peer.getSlots();
    if (sources <= 0 || targets <= 0) {
      return;
    }
    if (itemSearches == null) {
      itemSearches = new ItemSlotSearch[FACES.length];
      itemSearchMask = port.autoIoMask();
    }
    var search = itemSearches[faceIndex];
    if (search == null) {
      search = itemSearches[faceIndex] = new ItemSlotSearch();
    }
    int window = Math.min(targets, MachineConfig.MAX_ITEM_BUS_SLOTS);
    boolean probed = false;
    for (int work = 0; work < ITEM_PROBES; work++) {
      int from;
      int to;
      ItemStack offered;
      SourceItem candidate = null;
      if (!probed) {
        // This fair capability-only pass includes virtual or filtered slots.
        probed = true;
        if (search.probeSource >= sources) {
          search.probeSource = 0;
        }
        if (search.probeTarget >= targets) {
          search.advanceProbeSource(sources);
        }
        from = search.probeSource;
        to = search.probeTarget;
        offered = offer(source, from);
        if (offered.isEmpty() || ++search.probeTarget >= targets) {
          search.advanceProbeSource(sources);
        }
      } else if (work == ITEM_PROBES - 1 && search.lastSource >= 0) {
        from = search.lastSource;
        to = search.lastTarget;
        search.lastSource = -1;
        offered = offer(source, from);
      } else if (search.collected < window) {
        search.collect(target, targets, input);
        continue;
      } else if (search.shouldInspect(sources)) {
        from = (int) (((long) search.firstSource + search.inspected++) % sources);
        search.discover(from, offer(source, from));
        continue;
      } else if (!search.pending.isEmpty()) {
        candidate = search.pending.removeFirst();
        from = candidate.slot;
        offered = offer(source, from);
        if (!ItemStack.isSameItemSameComponents(candidate.key, offered)) {
          search.known.remove(candidate.key);
          continue;
        }
        to = candidate.next(search.empty);
      } else {
        search.nextWindow(sources, targets, window);
        continue;
      }
      if (!offered.isEmpty()
          && to >= 0
          && to < targets
          && moveItems(level, port, neighbor, face, peer, target, from, to, offered)) {
        if (candidate != null) {
          search.known.remove(candidate.key);
        }
        search.lastSource = from;
        search.lastTarget = to;
        return;
      }
      if (candidate != null && candidate.hasNext(search.empty)) {
        search.pending.addLast(candidate);
      }
    }
  }

  private static ItemStack offer(IItemHandler source, int slot) {
    return slot < source.getSlots() ? source.extractItem(slot, 64, true) : ItemStack.EMPTY;
  }

  /**
   * Slot indices survive a resizing handler. Every move rechecks current bounds
   * and actual acceptance.
   */
  private static final class ItemSlotSearch {
    private Object2ObjectOpenCustomHashMap<ItemStack, MatchingSlots> destinations = new Object2ObjectOpenCustomHashMap<>(
        ItemStackLinkedSet.TYPE_AND_TAG);
    private Object2ObjectOpenCustomHashMap<ItemStack, SourceItem> known = new Object2ObjectOpenCustomHashMap<>(
        ItemStackLinkedSet.TYPE_AND_TAG);
    private final ArrayDeque<SourceItem> pending = new ArrayDeque<>();
    private final IntArrayList empty = new IntArrayList();
    private int probeSource, probeTarget;
    private int firstTarget, collected, firstSource, inspected;
    private int lastSource = -1, lastTarget;
    private boolean inspectNext;

    private void advanceProbeSource(int sources) {
      probeSource = (probeSource + 1) % sources;
      probeTarget = 0;
    }

    private void collect(IItemHandler target, int targets, boolean local) {
      int slot = (int) (((long) firstTarget + collected++) % targets);
      if (slot >= target.getSlots()) {
        return;
      }
      var contents = target.getStackInSlot(slot);
      if (contents.isEmpty()) {
        empty.add(slot);
        return;
      }
      int count = contents.getCount();
      if (count >= target.getSlotLimit(slot)) {
        return;
      }
      boolean nativeSpace = count < contents.getMaxStackSize();
      if (!nativeSpace && local) {
        return;
      }
      var slots = destinations.get(contents);
      if (slots == null) {
        slots = new MatchingSlots();
        destinations.put(contents.copyWithCount(1), slots);
      }
      (nativeSpace ? slots.partial : slots.expanded).add(slot);
    }

    private boolean shouldInspect(int sources) {
      if (inspected >= sources || destinations.isEmpty() && empty.isEmpty()) {
        return false;
      }
      if (known.size() >= MachineConfig.MAX_ITEM_BUS_SLOTS) {
        if (!pending.isEmpty()) {
          return false;
        }
        // Large external inventories continue in bounded batches of distinct keys.
        known = new Object2ObjectOpenCustomHashMap<>(ItemStackLinkedSet.TYPE_AND_TAG);
      }
      inspectNext = !inspectNext;
      return pending.isEmpty() || inspectNext;
    }

    private void discover(int slot, ItemStack offered) {
      if (offered.isEmpty()) {
        return;
      }
      var existing = known.get(offered);
      if (existing != null) {
        existing.slot = slot;
        return;
      }
      var matches = destinations.get(offered);
      if (matches == null && empty.isEmpty()) {
        return;
      }
      var item = new SourceItem(offered.copyWithCount(1), slot, matches);
      known.put(item.key, item);
      pending.addLast(item);
    }

    private void nextWindow(int sources, int targets, int window) {
      long advance = window == targets ? 1 : window;
      firstTarget = (int) ((firstTarget + advance) % targets);
      firstSource = (firstSource + 1) % sources;
      collected = 0;
      inspected = 0;
      empty.clear();
      if (!destinations.isEmpty()) {
        destinations = new Object2ObjectOpenCustomHashMap<>(ItemStackLinkedSet.TYPE_AND_TAG);
      }
      if (!known.isEmpty()) {
        known = new Object2ObjectOpenCustomHashMap<>(ItemStackLinkedSet.TYPE_AND_TAG);
      }
    }
  }

  private static final class MatchingSlots {
    private final IntArrayList partial = new IntArrayList();
    private final IntArrayList expanded = new IntArrayList();
  }

  /** A round-robin insertion search for one distinct item and component set. */
  private static final class SourceItem {
    private final ItemStack key;
    private final MatchingSlots matches;
    private int slot, next;

    private SourceItem(ItemStack key, int slot, MatchingSlots matches) {
      this.key = key;
      this.slot = slot;
      this.matches = matches;
    }

    private boolean hasNext(IntArrayList empty) {
      return next < empty.size() + (matches == null ? 0 : matches.partial.size() + matches.expanded.size());
    }

    private int next(IntArrayList empty) {
      int index = next++;
      if (matches != null) {
        if (index < matches.partial.size()) {
          return matches.partial.getInt(index);
        }
        index -= matches.partial.size();
        if (index < matches.expanded.size()) {
          return matches.expanded.getInt(index);
        }
        index -= matches.expanded.size();
      }
      return empty.getInt(index);
    }
  }

  private static boolean moveItems(ServerLevel level, MachinePortBlockEntity port, BlockPos neighbor, Direction face, IItemHandler peer, IItemHandler target, int from, int to, ItemStack offered) {
    if (to >= target.getSlots()) {
      return false;
    }
    long revision = port.resourceRevision();
    int count = offered.getCount() - target.insertItem(to, offered.copy(), true).getCount();
    if (count <= 0
        || count > offered.getCount()
        || port.isRemoved()
        || !port.autoIoEnabled(face)
        || revision != port.resourceRevision()) {
      return false;
    }
    boolean input = port.kind().isInput();
    if ((input ? from : to) >= peer.getSlots()) {
      return false;
    }
    int localSlot = input ? to : from;
    var before = port.inventory().getStackInSlot(localSlot).copy();
    try (var lease = port.acquireItemStart(revision)) {
      if (input) {
        var received = peer.extractItem(from, count, false);
        if (received.isEmpty()) {
          return false;
        }
        if (received.getCount() > count || !ItemStack.isSameItemSameComponents(received, offered)) {
          // A changing external source can return a different stack after simulation.
          lease.resolve(false);
          var remaining = from < peer.getSlots() ? peer.insertItem(from, received, false) : received;
          if (!remaining.isEmpty()) {
            Containers.dropItemStack(level, neighbor.getX(), neighbor.getY(), neighbor.getZ(), remaining);
          }
          return true;
        }
        lease.replaceSlot(localSlot, received.copyWithCount(before.getCount() + received.getCount()));
      } else {
        var remainder = peer.insertItem(to, offered.copyWithCount(count), false);
        int moved = count - remainder.getCount();
        if (moved < 0
            || moved > count
            || !remainder.isEmpty() && !ItemStack.isSameItemSameComponents(offered, remainder)) {
          throw new IllegalStateException("Invalid adjacent item insertion");
        }
        if (moved == 0) {
          return false;
        }
        lease.replaceSlot(localSlot, before.copyWithCount(before.getCount() - moved));
      }
      lease.resolve(true);
      lease.publish();
    }
    return true;
  }

  private static long transferFluid(ServerLevel level, MachinePortBlockEntity port, BlockPos neighbor, Direction face, long cursor) {
    var peer = level.getCapability(Capabilities.FluidHandler.BLOCK, neighbor, face.getOpposite());
    if (peer == null || peer == port.fluidCapability()) {
      return cursor;
    }
    boolean input = port.kind().isInput();
    var local = port.fluidTank();
    var stored = local.getFluid().copy();
    FluidStack offered;
    if (input) {
      int tanks = peer.getTanks();
      if (tanks <= 0 || local.getSpace() == 0) {
        return cursor;
      }
      int index = (int) (cursor % tanks);
      cursor = (index + 1L) % tanks;
      var candidate = peer.getFluidInTank(index);
      int accepted = local.fill(candidate, FluidAction.SIMULATE);
      offered = candidate.copyWithAmount(Math.min(FLUID_PER_VISIT, accepted));
    } else {
      offered = stored.copyWithAmount(Math.min(FLUID_PER_VISIT, stored.getAmount()));
    }
    if (offered.isEmpty() || port.isRemoved() || !port.autoIoEnabled(face)) {
      return cursor;
    }
    try (var lease = input ? port.acquireFluidStart(port.resourceRevision()) : port
        .acquireFluidOutputStart(port.resourceRevision())) {
      if (input) {
        var moved = peer.drain(offered, FluidAction.EXECUTE);
        if (!moved.isEmpty()
            && (moved.getAmount() > offered.getAmount()
                || !FluidStack.isSameFluidSameComponents(moved, offered)
                || !lease.fillExact(moved))) {
          throw new IllegalStateException("Invalid adjacent fluid extraction");
        }
      } else {
        int moved = peer.fill(offered.copy(), FluidAction.EXECUTE);
        if (moved < 0 || moved > offered.getAmount() || moved > 0 && !lease.drainExact(offered.copyWithAmount(moved))) {
          throw new IllegalStateException("Invalid adjacent fluid insertion");
        }
      }
      lease.resolve(true);
      lease.publish();
    }
    return cursor;
  }
}
