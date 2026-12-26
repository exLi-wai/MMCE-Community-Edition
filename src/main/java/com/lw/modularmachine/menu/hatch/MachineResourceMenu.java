package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.fluids.FluidStack;

public final class MachineResourceMenu extends PlayerInventoryMenu implements HatchAutoIoMenu {

    private final MachineHatchBlockEntity hatch;
    private final ResourceLocation hatchId;
    private final FaceSettings faceSettings;
    private MachinePayloads.ResourceHatchStatusPayload status;
    private MachinePayloads.ResourceHatchStatusPayload lastSentStatus;

    public MachineResourceMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, MenuBlockEntities.read(inventory, data, MachineHatchBlockEntity.class, "resource port"));
    }

    public MachineResourceMenu(int id, Inventory inventory, MachineHatchBlockEntity hatch) {
        super(MachineRegistries.RESOURCE_MENU.get(), id, inventory, 84);
        this.hatch = hatch;
        hatchId = BuiltInRegistries.BLOCK.getKey(hatch.getBlockState().getBlock());
        faceSettings = new FaceSettings(hatch, inventory.player);
        addDataSlot(faceSettings);
        if (viewer instanceof ServerPlayer) {
            this.lastSentStatus = MachinePayloads.resourceStatus(hatch);
        }
    }

    public MachineHatchBlockEntity hatch() {
        return hatch;
    }

    @Override
    public ResourceLocation hatchId() {
        return hatchId;
    }

    @Override
    public FaceSettings faceSettings() {
        return faceSettings;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        return stillValid(player) && (handleAutoIoButton(player, button) || GroupInputMenu.open(player, hatch, button));
    }

    public void acceptStatus(MachinePayloads.ResourceHatchStatusPayload status) {
        if (status.position().equals(hatch.getBlockPos()) && status.kind() == hatch.resources().kind()) {
            this.status = status;
        }
    }

    public MachinePayloads.ResourceHatchStatusPayload status() {
        return status;
    }

    @Override
    public boolean stillValid(Player player) {
        return hatch.menuValid(player);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer serverPlayer) || !(hatch.getLevel() instanceof ServerLevel) || !stillValid(viewer)) {
            return;
        }
        var current = MachinePayloads.resourceStatus(hatch);
        if (!sameStatus(lastSentStatus, current)) {
            lastSentStatus = current;
            MachineNetwork.sendToPlayer(serverPlayer, MachinePayloads.RESOURCE_STATUS_TYPE, current);
        }
    }

    private static boolean sameStatus(MachinePayloads.ResourceHatchStatusPayload before, MachinePayloads.ResourceHatchStatusPayload after) {
        return before != null && before.position().equals(after.position()) && before.kind() == after.kind() && before.amount() == after.amount() && before.capacity() == after.capacity() && before.transferLimit() == after.transferLimit() && FluidStack.matches(before.fluid(), after.fluid()) && before.chemical().equals(after.chemical());
    }
}
