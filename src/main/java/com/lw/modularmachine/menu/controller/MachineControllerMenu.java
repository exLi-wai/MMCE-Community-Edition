package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.controller.query.ControllerInspection;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineMenu;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

public final class MachineControllerMenu extends ControllerBlueprintMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "machine_controller");

    private final MachineControllerBlockEntity controller;
    private MachinePayloads.ControllerStatusPayload status;
    private MachinePayloads.ControllerStatusPayload lastSentStatus;

    public MachineControllerMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory,
                MenuBlockEntities.read(inventory, data, MachineControllerBlockEntity.class, "machine controller"));
    }

    public MachineControllerMenu(int id, Inventory inventory, MachineControllerBlockEntity controller) {
        super(MachineMenu.CONTROLLER.get(), id, inventory, controller, controller.blueprintInventory(), 8, 151, ControllerMenu.blockId(controller));
        this.controller = controller;
    }

    public MachineControllerBlockEntity controller() {
        return controller;
    }

    public void acceptStatus(MachinePayloads.ControllerStatusPayload status) {
        if (viewer.containerMenu != this || !status.position().equals(controller.getBlockPos())) {
            return;
        }
        if (this.status == null || status.definitionEpoch() >= this.status.definitionEpoch()) {
            this.status = status;
        }
    }

    public MachinePayloads.ControllerStatusPayload status() {
        // A budgeted controller visual update can deliver the new machine ID after this snapshot.
        if (status == null || viewer.containerMenu != this || !status.machineId().equals(controller.machineId()) || !stillValid(viewer)) {
            return null;
        }
        return status;
    }

    @Override
    public boolean stillValid(Player player) {
        return !controller.isRemoved() && controller.schemaSupported() && PlayerInventorySlots.withinReach(player, controller);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer serverPlayer) || viewer.containerMenu != this || !stillValid(viewer)) {
            return;
        }
        var current = ControllerInspection.inspectForMenu(controller)
                .map(snapshot -> MachinePayloads.ControllerStatusPayload.from(snapshot, controller.performance())).orElse(null);
        if (current != null && !current.equals(lastSentStatus)) {
            lastSentStatus = current;
            MachineNetwork.sendToPlayer(serverPlayer, MachinePayloads.STATUS_TYPE, current);
        }
        sendGuiData(serverPlayer);
    }
}
