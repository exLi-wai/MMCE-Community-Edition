package com.lw.modularmachine.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Internal wire prefix only. The codec chooses the UUID meaning and the menu
 * authorizes edits.
 */
public record MenuPayloads(int containerId, BlockPos position, UUID identity) {

    public static MenuPayloads read(RegistryFriendlyByteBuf buffer) {
        return new MenuPayloads(buffer.readVarInt(), buffer.readBlockPos(), buffer.readUUID());
    }

    public static void write(RegistryFriendlyByteBuf buffer, int containerId, BlockPos position, UUID identity) {
        buffer.writeVarInt(containerId);
        buffer.writeBlockPos(position);
        buffer.writeUUID(identity);
    }

    public static <M extends AbstractContainerMenu> void dispatch(IPayloadContext context, Class<M> type, BiConsumer<M, ServerPlayer> action) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player && type.isInstance(player.containerMenu)) {
                action.accept(type.cast(player.containerMenu), player);
            }
        });
    }
}
