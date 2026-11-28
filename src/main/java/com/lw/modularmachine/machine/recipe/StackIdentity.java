package com.lw.modularmachine.machine.recipe;

import net.minecraft.world.item.ItemStack;

/**
 * Exact identity for aggregating declared item amounts during recipe validation
 * and planning.
 */
record StackIdentity(ItemStack prototype, String selector) {
  @Override
  public int hashCode() {
    int stackHash = 31 * System.identityHashCode(prototype.getItem()) + prototype.getComponents().hashCode();
    return 31 * stackHash + selector.hashCode();
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof StackIdentity key
        && selector.equals(key.selector)
        && ItemStack.isSameItemSameComponents(prototype, key.prototype);
  }
}
