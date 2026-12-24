package com.lw.modularmachine.mixin.minecraft;

import com.lw.modularmachine.machine.factory.FactoryDropState;

import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reconcile only writes that passed vanilla's creative, slot and drop checks.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class CreativeFactorySlotMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleSetCreativeModeSlot",
            cancellable = true,
            require = 2,
            at = {
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;setByPlayer(Lnet/minecraft/world/item/ItemStack;)V"),
                    @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;drop(Lnet/minecraft/world/item/ItemStack;Z)Lnet/minecraft/world/entity/item/ItemEntity;") })
    private void MMCECE$restoreFactory(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo callback) {
        if (!FactoryDropState.prepareCreativeWrite(player.inventoryMenu, packet.slotNum(), packet.itemStack())) {
            callback.cancel();
            player.inventoryMenu.sendAllDataToRemote();
        }
    }
}
