package com.lw.modularmachine.menu;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

/**
 * Internal machine menus whose only real slots are the viewer's main inventory
 * and hotbar.
 */
public abstract class PlayerInventoryMenu extends AbstractContainerMenu {

    protected final Player viewer;

    protected PlayerInventoryMenu(MenuType<?> type, int id, Inventory inventory, int inventoryY) {
        super(type, id);
        viewer = inventory.player;
        PlayerInventorySlots.add(inventory, this::addSlot, 8, inventoryY, inventoryY + 58);
    }

    @Override
    public final ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player)) {
            return ItemStack.EMPTY;
        }
        return PlayerInventorySlots.quickMove(player, index, slots, this::moveItemStackTo);
    }
}
