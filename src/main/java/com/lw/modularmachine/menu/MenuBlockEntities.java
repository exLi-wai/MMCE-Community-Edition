package com.lw.modularmachine.menu;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Internal helper that resolves the block entity named in a menu's opening
 * data.
 */
public final class MenuBlockEntities {
  private MenuBlockEntities() {
  }

  public static <T extends BlockEntity> T read(Inventory inventory, FriendlyByteBuf data, Class<T> type, String name) {
    if (data == null || data.readableBytes() < Long.BYTES) {
      throw new IllegalStateException("Missing opening position for " + name + " menu");
    }
    var entity = inventory.player.level().getBlockEntity(data.readBlockPos());
    if (type.isInstance(entity)) {
      return type.cast(entity);
    }
    throw new IllegalStateException("Missing " + name + " while opening menu");
  }
}
