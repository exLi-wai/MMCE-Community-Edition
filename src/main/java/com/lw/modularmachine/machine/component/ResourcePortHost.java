package com.lw.modularmachine.machine.component;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.level.Level;

/**
 * Internal identity of a physical port. Retain the host itself in live proofs
 * and weak addresses.
 */
public interface ResourcePortHost extends MenuProvider {
  ResourcePortComponent resources();

  BlockPos getBlockPos();

  Level getLevel();

  boolean isRemoved();

  void openMenu(ServerPlayer player);
}
