package com.lw.modularmachine.menu.upgrade;

import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPages;
import com.lw.modularmachine.registry.MachineRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.SlotItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;

public final class UpgradeBusMenu extends AbstractContainerMenu {
  private final UpgradeBusBlockEntity bus;
  private final Player viewer;
  private UpgradeBusPayloads.Status status;
  private UpgradeBusPayloads.Status lastSentStatus;
  private final UpgradeBusPages.Receiver pages = new UpgradeBusPages.Receiver();
  private long sequence;

  public UpgradeBusMenu(int id, Inventory inventory, FriendlyByteBuf data) {
    this(id, inventory, MenuBlockEntities.read(inventory, data, UpgradeBusBlockEntity.class, "upgrade bus"));
  }

  public UpgradeBusMenu(int id, Inventory inventory, UpgradeBusBlockEntity bus) {
    super(MachineRegistries.UPGRADE_BUS_MENU.get(), id);
    this.bus = bus;
    viewer = inventory.player;
    for (int i = 0; i < bus.slotCount(); i++) {
      addSlot(new SlotItemHandler(bus.inventory(), i, 8 + i % 3 * 18, 17 + i / 3 * 18));
    }
    PlayerInventorySlots.add(inventory, this::addSlot, 8, 131, 189);
  }

  public UpgradeBusBlockEntity bus() {
    return bus;
  }

  public int upgradeSlots() {
    return bus.slotCount();
  }

  public UpgradeBusPayloads.Status status() {
    return status;
  }

  public void acceptPage(UpgradeBusPages.Page page) {
    var next = pages.accept(page, containerId, bus.getBlockPos(), viewer.registryAccess());
    if (next != null) {
      acceptStatus(next);
    }
  }

  @Override
  public void removed(Player player) {
    pages.clear();
    super.removed(player);
  }

  public void acceptStatus(UpgradeBusPayloads.Status next) {
    if (next.containerId() == containerId
        && next.position().equals(bus.getBlockPos())
        && (status == null
            || next.revision() >= status.revision() && next.bindingRevision() >= status.bindingRevision())) {
      status = next;
    }
  }

  @Override
  public void broadcastChanges() {
    super.broadcastChanges();
    if (!(viewer instanceof ServerPlayer serverPlayer) || serverPlayer.containerMenu != this || !stillValid(viewer)) {
      return;
    }
    var current = UpgradeBusPayloads.capture(containerId, bus);
    if (!current.equals(lastSentStatus)) {
      UpgradeBusPages.send(
          current,
          ++sequence,
          serverPlayer.registryAccess(),
          page -> PacketDistributor.sendToPlayer(serverPlayer, page));
      lastSentStatus = current;
    }
  }

  @Override
  public boolean stillValid(Player player) {
    return !bus.isRemoved() && bus.schemaSupported() && PlayerInventorySlots.withinReach(player, bus);
  }

  @Override
  public ItemStack quickMoveStack(Player player, int index) {
    if (!stillValid(player) || index < 0 || index >= slots.size()) {
      return ItemStack.EMPTY;
    }
    var slot = slots.get(index);
    if (!slot.hasItem()) {
      return ItemStack.EMPTY;
    }
    var original = slot.getItem().copy();
    int busSlots = bus.slotCount();
    if (!PlayerInventorySlots
        .moveBetweenMachineAndPlayer(slot.getItem(), index, busSlots, slots.size(), this::moveItemStackTo)) {
      return ItemStack.EMPTY;
    }
    if (index < busSlots) {
      bus.inventory().setStackInSlot(index, slot.getItem().copy());
    } else {
      slot.setChanged();
    }
    slot.onTake(player, slot.getItem());
    return original;
  }
}
