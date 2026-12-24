package com.lw.modularmachine.machine.recipe.ingredient;

import net.minecraft.world.item.ItemStack;

/**
 * Internal exact identity for aggregating declared item amounts during recipe
 * validation and planning.
 */
public record StackIdentity(ItemStack prototype, String selector) {

    @Override
    public int hashCode() {
        int stackHash = 31 * System.identityHashCode(prototype.getItem()) + prototype.getComponents().hashCode();
        return 31 * stackHash + selector.hashCode();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof StackIdentity key && selector.equals(key.selector) && ItemStack.isSameItemSameComponents(prototype, key.prototype);
    }
}
