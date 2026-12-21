package com.lw.modularmachine.api.component;

import net.minecraft.nbt.CompoundTag;

/**
 * Per-entity state shared by world saves and client updates. Implementations
 * own only their keys in the shared tag. Never write private inventories or
 * server bindings here. Restoring a snapshot must not publish changes.
 */
public interface BlockEntityVisualState {
  void save(CompoundTag tag);

  void restore(CompoundTag tag);
}
