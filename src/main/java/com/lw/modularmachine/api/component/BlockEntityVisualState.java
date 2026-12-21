package com.lw.modularmachine.api.component;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.HolderLookup;

/**
 * Per-entity state shared by world saves and client updates. Implementations
 * own only their keys in the shared tag. Never write private inventories or
 * server bindings here. Restoring a snapshot must not publish changes.
 */
public interface BlockEntityVisualState extends BlockEntityComponent {
  @Override
  default void save(CompoundTag tag, HolderLookup.Provider registries) {
    save(tag);
  }

  @Override
  default void restore(CompoundTag tag, HolderLookup.Provider registries) {
    restore(tag);
  }

  void save(CompoundTag tag);

  void restore(CompoundTag tag);
}
