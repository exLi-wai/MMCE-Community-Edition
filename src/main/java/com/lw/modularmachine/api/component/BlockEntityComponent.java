package com.lw.modularmachine.api.component;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

/**
 * One instance per host. Persistence uses the host tag and is independent of
 * compact visual updates.
 */
public interface BlockEntityComponent {
  /** Check live write guards before any component restores state. */
  default void validateLoad() {
  }

  void save(CompoundTag tag, HolderLookup.Provider registries);

  void restore(CompoundTag tag, HolderLookup.Provider registries);

  /** Called after the host joins its level, including chunk reload. */
  default void attached() {
  }

  /**
   * Release transient observations on removal or chunk unload. May run more than
   * once.
   */
  default void detach() {
  }
}
