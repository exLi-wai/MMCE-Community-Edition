package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.FactoryStatusSync;
import java.util.List;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.registry.MachineRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;

public final class FactoryControllerMenu extends ControllerBlueprintMenu {
  private final FactoryControllerBlockEntity factory;
  private final Player viewer;
  private final FactoryStatusSync.Sender sender = new FactoryStatusSync.Sender();
  private final FactoryStatusSync.Receiver receiver = new FactoryStatusSync.Receiver();
  private String guiCustomData = "{}";
  private String lastSentGuiData;

  public String guiCustomData() {
    return guiCustomData;
  }

  public void acceptGuiData(ControllerGuiDataPayloads.Update update) {
    if (update.containerId() == containerId
        && factory.getLevel() != null
        && update.dimension().equals(factory.getLevel().dimension().location())
        && update.position().equals(factory.getBlockPos())
        && update.machine().equals(factory.machineId())) {
      guiCustomData = update.customData();
    }
  }

  public FactoryControllerMenu(int id, Inventory inventory, FriendlyByteBuf data) {
    this(id, inventory,
        MenuBlockEntities.read(inventory, data, FactoryControllerBlockEntity.class, "factory controller"));
  }

  public FactoryControllerMenu(int id, Inventory inventory, FactoryControllerBlockEntity factory) {
    super(MachineRegistries.FACTORY_CONTROLLER_MENU.get(), id, inventory, factory.blueprintInventory(), 112, 255);
    this.factory = factory;
    this.viewer = inventory.player;
  }

  public FactoryControllerBlockEntity factory() {
    return factory;
  }

  public void acceptPage(MachinePayloads.FactoryStatusPage page) {
    if (page.containerId() != containerId || !page.position().equals(factory.getBlockPos())) {
      return;
    }
    receiver.accept(page.part(), page.position(), viewer.registryAccess());
  }

  @Override
  public void removed(Player player) {
    sender.clear();
    receiver.clear();
    super.removed(player);
  }

  public MachinePayloads.FactoryStatusPayload status() {
    return receiver.status();
  }

  public List<MachinePayloads.FactoryStatusThread> threads() {
    return receiver.threads();
  }

  public void sendLockAction(String threadId, ResourceLocation recipeId) {
    sendThreadAction(threadId, MachinePayloads.FactoryAction.SET_LOCKED_RECIPE, recipeId, false);
  }

  public void sendEnabledAction(String threadId, boolean enabled) {
    sendThreadAction(threadId, MachinePayloads.FactoryAction.SET_ENABLED, null, enabled);
  }

  public void sendParallelLimitAction(String threadId, int parallelLimit, long upgradeRevision) {
    var thread = actionThread(threadId);
    if (thread == null) {
      return;
    }
    PacketDistributor.sendToServer(
        new MachinePayloads.FactoryThreadActionPayload(
            MachinePayloads.PROTOCOL_VERSION,
            factory.getBlockPos(),
            threadId,
            thread.revision(),
            MachinePayloads.FactoryAction.SET_PARALLEL_LIMIT,
            null,
            thread.enabled(),
            parallelLimit,
            upgradeRevision));
  }

  private MachinePayloads.FactoryStatusThread actionThread(String threadId) {
    if (viewer.level() == null || !viewer.level().isClientSide || status() == null || threadId == null) {
      return null;
    }
    return receiver.thread(threadId);
  }

  private void sendThreadAction(String threadId, MachinePayloads.FactoryAction action, ResourceLocation recipeId, boolean enabled) {
    var thread = actionThread(threadId);
    if (thread == null) {
      return;
    }
    PacketDistributor.sendToServer(
        new MachinePayloads.FactoryThreadActionPayload(
            MachinePayloads.PROTOCOL_VERSION,
            factory.getBlockPos(),
            threadId,
            thread.revision(),
            action,
            recipeId,
            enabled,
            thread.parallelLimit(),
            thread.upgradeRevision()));
  }

  @Override
  public boolean stillValid(Player player) {
    return !factory.isRemoved() && factory.persistentStateValid() && PlayerInventorySlots.withinReach(player, factory);
  }

  @Override
  public void broadcastChanges() {
    super.broadcastChanges();
    if (!(viewer instanceof ServerPlayer serverPlayer) || serverPlayer.containerMenu != this || !stillValid(viewer)) {
      return;
    }
    var page = sender.poll(factory, serverPlayer.serverLevel().getGameTime(), serverPlayer.registryAccess());
    if (page != null) {
      PacketDistributor
          .sendToPlayer(serverPlayer, new MachinePayloads.FactoryStatusPage(containerId, factory.getBlockPos(), page));
    }
    String data = factory.scriptStateAvailable() ? factory.scriptState().snapshot().customData() : "{}";
    if (!data.equals(lastSentGuiData)) {
      lastSentGuiData = data;
      PacketDistributor.sendToPlayer(
          serverPlayer,
          new ControllerGuiDataPayloads.Update(
              containerId,
              factory.getLevel().dimension().location(),
              factory.getBlockPos(),
              factory.machineId(),
              data));
    }
  }
}
