package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.menu.PlayerInventorySlots;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Hatches that can reopen their own menu from the shared input group screen. */
public interface HatchMenuHost extends ResourceHatchHost, MenuProvider {

    void openMenu(ServerPlayer player);

    static <T extends BlockEntity & HatchMenuHost> InteractionResult openFromBlock(MMBaseBlock<T> block, Level level, BlockPos pos, Player player) {
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            var hatch = block.getBlockEntity(level, pos);
            if (hatch != null) {
                if (hatch.hatchChannels().stream().anyMatch(channel -> channel.resources().schemaSupported())) {
                    hatch.openMenu(serverPlayer);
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
        var channel = hatchChannel(channelId).orElse(null);
        return channel != null && channel.host() == this && channel.resources().owner() == this && channel.resources().schemaSupported();
    }

    default boolean menuValid(Player player) {
        return hostValid(player) && hatchChannels().stream().allMatch(channel -> channel.resources().schemaSupported());
    }

    default boolean inputGroupMenuValid(Player player) {
        return hostValid(player) && !player.isSpectator() && inputGroup().valid();
    }

    default boolean mayConfigureInputGroup(Player player) {
        return hostValid(player) && hasConfigurationPermission(player) && inputGroup().canEdit();
    }

    default boolean mayConfigure(Player player, String channelId) {
        return menuValid(player, channelId) && hasConfigurationPermission(player);
    }

    default boolean mayConfigure(Player player) {
        return menuValid(player) && hasConfigurationPermission(player);
    }

    private boolean hasConfigurationPermission(Player player) {
        return !player.isSpectator() && player.mayBuild() && player.level().mayInteract(player, getBlockPos());
    }
}
