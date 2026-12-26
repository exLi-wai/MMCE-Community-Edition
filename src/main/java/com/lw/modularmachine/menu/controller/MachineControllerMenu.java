package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.controller.query.ControllerInspection;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

public final class MachineControllerMenu extends ControllerBlueprintMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "machine_controller");

    private final MachineControllerBlockEntity controller;
    private final Player viewer;
    private MachinePayloads.ControllerStatusPayload status;
    private MachinePayloads.ControllerStatusPayload lastSentStatus;
    private String guiCustomData = "{}";
    private String lastSentGuiData;

    public String guiCustomData() {
        return guiCustomData;
    }

    public void acceptGuiData(ControllerGuiDataPayloads.Update update) {
        if (update.containerId() == containerId && controller.getLevel() != null && update.dimension().equals(controller.getLevel().dimension().location()) && update.position().equals(controller.getBlockPos()) && update.machine().equals(controller.machineId())) {
            guiCustomData = update.customData();
        }
    }

    public MachineControllerMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory,
                MenuBlockEntities.read(inventory, data, MachineControllerBlockEntity.class, "machine controller"));
    }

    public MachineControllerMenu(int id, Inventory inventory, MachineControllerBlockEntity controller) {
        super(MachineRegistries.CONTROLLER_MENU.get(), id, inventory, controller.blueprintInventory(), 8, 151, ControllerMenu.blockId(controller));
        this.controller = controller;
        this.viewer = inventory.player;
    }

    public MachineControllerBlockEntity controller() {
        return controller;
    }

    public void acceptStatus(MachinePayloads.ControllerStatusPayload status) {
        if (status.position().equals(controller.getBlockPos())) {
            this.status = status;
        }
    }

    public MachinePayloads.ControllerStatusPayload status() {
        return status;
    }

    @Override
    public boolean stillValid(Player player) {
        return !controller.isRemoved() && controller.schemaSupported() && PlayerInventorySlots.withinReach(player, controller);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer serverPlayer) || !stillValid(viewer)) {
            return;
        }
        var current = ControllerInspection.inspectForMenu(controller)
                .map(snapshot -> MachinePayloads.ControllerStatusPayload.from(snapshot, controller.performance())).orElse(null);
        if (current != null && !current.equals(lastSentStatus)) {
            lastSentStatus = current;
            MachineNetwork.sendToPlayer(serverPlayer, MachinePayloads.STATUS_TYPE, current);
        }
        String data = controller.scriptStateAvailable() ? controller.scriptState().snapshot().customData() : "{}";
        if (!data.equals(lastSentGuiData)) {
            lastSentGuiData = data;
            MachineNetwork.sendToPlayer(
                    serverPlayer,
                    ControllerGuiDataPayloads.TYPE,
                    new ControllerGuiDataPayloads.Update(
                            containerId,
                            controller.getLevel().dimension().location(),
                            controller.getBlockPos(),
                            controller.machineId(),
                            data));
        }
    }
}
