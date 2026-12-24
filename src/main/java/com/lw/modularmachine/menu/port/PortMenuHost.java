package com.lw.modularmachine.menu.port;

import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.machine.component.ResourcePortHost;
import com.lw.modularmachine.menu.PlayerInventorySlots;

import net.minecraft.core.BlockPos;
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
                if (port.resources().schemaSupported()) {
                    port.openMenu(serverPlayer);
                } else {
                    player.displayClientMessage(port.resources().statusMessage(), false);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    default boolean menuValid(Player player) {
        return !isRemoved() && resources().schemaSupported() && player.level().hasChunkAt(getBlockPos()) && PlayerInventorySlots.withinReach(player, resources().owner());
    }

    default boolean mayConfigure(Player player) {
        return menuValid(player) && !player.isSpectator() && player.mayBuild() && player.level().mayInteract(player, getBlockPos());
    }
}
