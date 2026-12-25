package com.lw.modularmachine.menu.port;

import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventoryMenu;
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
import net.neoforged.neoforge.network.PacketDistributor;

public final class MachineResourceMenu extends PlayerInventoryMenu implements PortAutoIoMenu {

    private final MachinePortBlockEntity port;
    private final ResourceLocation portId;
    private final FaceSettings faceSettings;
    private MachinePayloads.ResourcePortStatusPayload status;
    private MachinePayloads.ResourcePortStatusPayload lastSentStatus;

    public MachineResourceMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, MenuBlockEntities.read(inventory, data, MachinePortBlockEntity.class, "resource port"));
    }

    public MachineResourceMenu(int id, Inventory inventory, MachinePortBlockEntity port) {
        super(MachineRegistries.RESOURCE_MENU.get(), id, inventory, 84);
        this.port = port;
        portId = BuiltInRegistries.BLOCK.getKey(port.getBlockState().getBlock());
        faceSettings = new FaceSettings(port, inventory.player);
        addDataSlot(faceSettings);
        if (viewer instanceof ServerPlayer) {
            this.lastSentStatus = MachinePayloads.resourceStatus(port);
        }
    }

    public MachinePortBlockEntity port() {
        return port;
    }

    @Override
    public ResourceLocation portId() {
        return portId;
    }

    @Override
    public FaceSettings faceSettings() {
        return faceSettings;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        return stillValid(player) && (handleAutoIoButton(player, button) || GroupInputMenu.open(player, port, button));
    }

    public void acceptStatus(MachinePayloads.ResourcePortStatusPayload status) {
        if (status.position().equals(port.getBlockPos()) && status.kind() == port.resources().kind()) {
            this.status = status;
        }
    }

    public MachinePayloads.ResourcePortStatusPayload status() {
        return status;
    }

    @Override
    public boolean stillValid(Player player) {
        return port.menuValid(player);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer serverPlayer) || !(port.getLevel() instanceof ServerLevel) || !stillValid(viewer)) {
            return;
        }
        var current = MachinePayloads.resourceStatus(port);
        if (!sameStatus(lastSentStatus, current)) {
            lastSentStatus = current;
            PacketDistributor.sendToPlayer(serverPlayer, current);
        }
    }

    private static boolean sameStatus(MachinePayloads.ResourcePortStatusPayload before, MachinePayloads.ResourcePortStatusPayload after) {
        return before != null && before.position().equals(after.position()) && before.kind() == after.kind() && before.amount() == after.amount() && before.capacity() == after.capacity() && before.transferLimit() == after.transferLimit() && FluidStack.matches(before.fluid(), after.fluid()) && before.chemical().equals(after.chemical());
    }
}
