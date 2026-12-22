package com.lw.modularmachine.menu.port;

import com.lw.modularmachine.machine.component.ResourcePortHost;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.MenuProvider;

/** Ports that can reopen their own menu from the shared input group screen. */
public interface PortMenuHost extends ResourcePortHost, MenuProvider {
  void openMenu(ServerPlayer player);

  default boolean menuValid(Player player) {
    return !isRemoved()
        && resources().schemaSupported()
        && player.level().hasChunkAt(getBlockPos())
        && PlayerInventorySlots.withinReach(player, resources().owner());
  }

  default boolean mayConfigure(Player player) {
    return menuValid(player)
        && !player.isSpectator()
        && player.mayBuild()
        && player.level().mayInteract(player, getBlockPos());
  }
}
