package com.lw.modularmachine.menu.port;

import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.machine.component.ResourcePortHost;
import com.lw.modularmachine.menu.PlayerInventorySlots;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Ports that can reopen their own menu from the shared input group screen. */
public interface PortMenuHost extends ResourcePortHost, MenuProvider {

    void openMenu(ServerPlayer player);

    static <T extends BlockEntity & PortMenuHost> InteractionResult openFromBlock(MMBaseBlock<T> block, Level level, BlockPos pos, Player player) {
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            var port = block.getBlockEntity(level, pos);
            if (port != null) {
                if (port.portChannels().stream().anyMatch(channel -> channel.resources().schemaSupported())) {
                    port.openMenu(serverPlayer);
                } else {
                    player.displayClientMessage(Component.translatable("message.mmcece.unsupported_schema"), false);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    default boolean hostValid(Player player) {
        return this instanceof BlockEntity entity && !isRemoved() && player.level().hasChunkAt(getBlockPos()) && PlayerInventorySlots.withinReach(player, entity);
    }

    default boolean menuValid(Player player, String channelId) {
        if (!hostValid(player)) {
            return false;
        }
        var channel = portChannel(channelId).orElse(null);
        return channel != null && channel.host() == this && channel.resources().owner() == this && channel.resources().schemaSupported();
    }

    default boolean menuValid(Player player) {
        return hostValid(player) && portChannels().stream().allMatch(channel -> channel.resources().schemaSupported());
    }

    default boolean mayConfigure(Player player, String channelId) {
        return menuValid(player, channelId) && !player.isSpectator() && player.mayBuild() && player.level().mayInteract(player, getBlockPos());
    }

    default boolean mayConfigure(Player player) {
        return menuValid(player) && !player.isSpectator() && player.mayBuild() && player.level().mayInteract(player, getBlockPos());
    }
}
