package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

public final class ParallelControllerMenu extends PlayerInventoryMenu implements ControllerMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "parallel_controller");

    private final ResourceLocation templateId;
    private final ParallelControllerBlockEntity parallel;
    private ParallelControllerPayloads.Status status, lastSent;

    public ParallelControllerMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory,
                MenuBlockEntities.read(inventory, data, ParallelControllerBlockEntity.class, "parallel controller"));
    }

    public ParallelControllerMenu(int id, Inventory inventory, ParallelControllerBlockEntity parallel) {
        super(MachineRegistries.PARALLEL_CONTROLLER_MENU.get(), id, inventory, 84);
        this.parallel = parallel;
        templateId = ControllerMenu.blockId(parallel);
    }

    @Override
    public ResourceLocation templateId() {
        return templateId;
    }

    public ParallelControllerPayloads.Status status() {
        return status;
    }

    public void acceptStatus(ParallelControllerPayloads.Status value) {
        if (value.containerId() == containerId && value.position().equals(parallel.getBlockPos()) && (status == null || status.instance().equals(value.instance()) && value.revision() >= status.revision())) {
            status = value;
        }
    }

    public void requestValue(int value) {
        if (status != null && status.editable() && value >= 0 && value <= status.maximum()) {
            MachineNetwork.sendToServer(
                    ParallelControllerPayloads.ACTION,
                    new ParallelControllerPayloads.Action(
                            containerId,
                            parallel.getBlockPos(),
                            status.instance(),
                            status.revision(),
                            status.maximum(),
                            value));
        }
    }

    public void apply(ServerPlayer player, ParallelControllerPayloads.Action action) {
        if (action.containerId() == containerId && stillValid(player) && action.position().equals(parallel.getBlockPos()) && action.instance().equals(parallel.instance()) && action.maximum() == parallel.maximum()) {
            parallel.update(player, action.revision(), action.value());
        }
        lastSent = null;
        broadcastChanges();
    }

    @Override
    public boolean stillValid(Player player) {
        return parallel.tier().configurable() && !parallel.isRemoved() && parallel.schemaSupported() && PlayerInventorySlots.withinReach(player, parallel);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (viewer instanceof ServerPlayer serverPlayer && stillValid(viewer)) {
            boolean editable = !viewer.isSpectator() && viewer.mayBuild() && viewer.level().mayInteract(viewer, parallel.getBlockPos());
            var current = new ParallelControllerPayloads.Status(
                    containerId,
                    parallel.getBlockPos(),
                    parallel.instance(),
                    parallel.revision(),
                    parallel.maximum(),
                    parallel.parallelism(),
                    editable);
            if (!current.equals(lastSent)) {
                lastSent = current;
                MachineNetwork.sendToPlayer(serverPlayer, ParallelControllerPayloads.STATUS, current);
            }
        }
    }
}
