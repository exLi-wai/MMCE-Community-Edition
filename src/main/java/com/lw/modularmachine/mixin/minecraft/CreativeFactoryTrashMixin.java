package com.lw.modularmachine.mixin.minecraft;

import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.CreativeFactoryDestroy;
import com.lw.modularmachine.registry.MachineDataComponents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Optional;

@Mixin(CreativeModeInventoryScreen.class)
public abstract class CreativeFactoryTrashMixin {

    @Shadow
    @Final
    private static SimpleContainer CONTAINER;

    @Shadow
    private Slot destroyItemSlot;

    @WrapMethod(method = "slotClicked")
    private void MMCECE$trash(Slot slot, int slotId, int button, ClickType type, Operation<Void> click) {
        var player = Minecraft.getInstance().player;
        // Only the creative list and trash use CONTAINER. Outside drops have no slot.
        if (player == null || slot == null || slot.container != CONTAINER || (slot != destroyItemSlot && type == ClickType.QUICK_CRAFT)) {
            click.call(slot, slotId, button, type);
            return;
        }
        if (slot == destroyItemSlot && type == ClickType.QUICK_MOVE && slot.mayPickup(player)) {
            // Must precede vanilla's empty slot writes.
            MachineNetwork.sendToServer(CreativeFactoryDestroy.TYPE, new CreativeFactoryDestroy(Optional.empty()));
        }
        var menu = player.inventoryMenu;
        var state = menu.getCarried().get(MachineDataComponents.FACTORY_DROP.get());
        click.call(slot, slotId, button, type);
        if (state != null && menu.getCarried().isEmpty()) {
            MachineNetwork.sendToServer(CreativeFactoryDestroy.TYPE, new CreativeFactoryDestroy(Optional.of(state.id())));
        }
    }
}
