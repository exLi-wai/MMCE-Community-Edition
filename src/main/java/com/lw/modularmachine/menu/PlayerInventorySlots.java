package com.lw.modularmachine.menu;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;
import java.util.function.Consumer;

/** Internal shared legacy player slot order and shift-click destinations. */
public final class PlayerInventorySlots {

    private PlayerInventorySlots() {}

    /**
     * Caller keeps its schema check; this checks physical identity and distance.
     */
    public static boolean withinReach(Player player, BlockEntity entity) {
        return entity.getLevel() == player.level() && player.level().getBlockEntity(entity.getBlockPos()) == entity && player.distanceToSqr(
                entity.getBlockPos().getX() + .5,
                entity.getBlockPos().getY() + .5,
                entity.getBlockPos().getZ() + .5) <= 64;
    }

    public static void add(Inventory inventory, Consumer<Slot> addSlot, int x, int inventoryY, int hotbarY) {
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                addSlot.accept(new Slot(inventory, 9 + row * 9 + column, x + column * 18, inventoryY + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) {
            addSlot.accept(new Slot(inventory, column, x + column * 18, hotbarY));
        }
    }

    @FunctionalInterface
    public interface Mover {

        boolean move(ItemStack stack, int start, int end, boolean reverse);
    }

    public static boolean moveBetweenMachineAndPlayer(ItemStack stack, int index, int firstPlayerSlot, int slotCount, Mover mover) {
        if (index < firstPlayerSlot) {
            return mover.move(stack, firstPlayerSlot, slotCount, true);
        }
        return mover.move(stack, 0, firstPlayerSlot, false);
    }

    public static boolean moveBetweenInventoryAndHotbar(ItemStack stack, int index, int firstPlayerSlot, int slotCount, Mover mover) {
        int hotbar = firstPlayerSlot + 27;
        if (index < hotbar) {
            return mover.move(stack, hotbar, slotCount, false);
        }
        return mover.move(stack, firstPlayerSlot, hotbar, false);
    }

    public static void finishMove(Player player, Slot slot, ItemStack remaining) {
        if (remaining.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        slot.onTake(player, remaining);
    }

    /** Caller checks menu validity before passing its player-only slot list. */
    static ItemStack quickMove(Player player, int index, List<Slot> slots, Mover mover) {
        if (index < 0 || index >= slots.size() || !slots.get(index).hasItem()) {
            return ItemStack.EMPTY;
        }
        var slot = slots.get(index);
        var original = slot.getItem().copy();
        if (!moveBetweenInventoryAndHotbar(slot.getItem(), index, 0, 36, mover)) {
            return ItemStack.EMPTY;
        }
        if (slot.getItem().isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        slot.onTake(player, slot.getItem());
        return original;
    }
}
