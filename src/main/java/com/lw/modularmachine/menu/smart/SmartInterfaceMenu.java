package com.lw.modularmachine.menu.smart;

import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.blockentity.mmcece.SmartInterfaceBlockEntity;
import com.lw.modularmachine.network.smart.SmartInterfacePayloads;
import com.lw.modularmachine.registry.MachineRegistries;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;

public final class SmartInterfaceMenu extends PlayerInventoryMenu {
  private final SmartInterfaceBlockEntity smart;
  private SmartInterfacePayloads.Status status;
  private SmartInterfacePayloads.Status lastSent;

  public SmartInterfaceMenu(int id, Inventory inventory, FriendlyByteBuf data) {
    this(id, inventory, MenuBlockEntities.read(inventory, data, SmartInterfaceBlockEntity.class, "smart interface"));
  }

  public SmartInterfaceMenu(int id, Inventory inventory, SmartInterfaceBlockEntity smart) {
    super(MachineRegistries.SMART_INTERFACE_MENU.get(), id, inventory, 84);
    this.smart = smart;
  }

  public SmartInterfaceBlockEntity smart() {
    return smart;
  }

  public SmartInterfacePayloads.Status status() {
    return status;
  }

  public void acceptStatus(SmartInterfacePayloads.Status value) {
    if (value.containerId() == containerId
        && value.position().equals(smart.getBlockPos())
        && (status == null || value.instance().equals(status.instance()) && value.revision() >= status.revision())) {
      status = value;
    }
  }

  public void requestValue(UUID instance, SmartInterfaceBlockEntity.Entry entry, double value) {
    PacketDistributor.sendToServer(
        new SmartInterfacePayloads.Action(
            containerId,
            smart.getBlockPos(),
            instance,
            entry.binding().controller(),
            entry.binding().type(),
            entry.binding().revision(),
            value));
  }

  public void refreshStatus() {
    lastSent = null;
    broadcastChanges();
  }

  @Override
  public void broadcastChanges() {
    super.broadcastChanges();
    if (viewer instanceof ServerPlayer player && player.containerMenu == this && stillValid(viewer)) {
      var value = new SmartInterfacePayloads.Status(
          containerId,
          smart.getBlockPos(),
          smart.instance(),
          smart.revision(),
          smart.schemaSupported(),
          smart.entries());
      if (!value.equals(lastSent)) {
        PacketDistributor.sendToPlayer(player, value);
        lastSent = value;
      }
    }
  }

  @Override
  public boolean stillValid(Player player) {
    return !smart.isRemoved() && PlayerInventorySlots.withinReach(player, smart);
  }
}
