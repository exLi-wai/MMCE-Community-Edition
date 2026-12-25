package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.item.MachineBlueprintItem;
import com.lw.modularmachine.machine.controller.ControllerBlueprintInventory;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.SlotItemHandler;

import java.util.Map;

/** Shared legacy slot order: 27 inventory, nine hotbar, then the blueprint. */
public abstract class ControllerBlueprintMenu extends AbstractContainerMenu implements ControllerMenu {

    private final ResourceLocation templateId;

    private final ControllerBlueprintInventory blueprints;
    private final PlayerInventorySlots.Layout layout = new PlayerInventorySlots.Layout();
    private final boolean clientSide;

    protected ControllerBlueprintMenu(MenuType<?> type, int id, Inventory inventory, ControllerBlueprintInventory blueprints, int playerX, int blueprintX, ResourceLocation templateId) {
        super(type, id);
        this.templateId = templateId;
        this.blueprints = blueprints;
        clientSide = inventory.player.level().isClientSide;
        PlayerInventorySlots.add(inventory, this::addSlot, playerX, 131, 189);
        addSlot(blueprintSlot(new Position(blueprintX, 8)));
    }

    @Override
    public final ResourceLocation templateId() {
        return templateId;
    }

    /**
     * Repositions only the client view. Physical slot numbers and quick-move
     * ranges remain the legacy 27 + 9 + blueprint order.
     */
    @Override
    public final boolean positionSlots(Map<Integer, Position> visible) {
        if (!clientSide || !layout.publish(slots, 0, visible, (index, point) -> blueprintSlot(point))) {
            return false;
        }
        resetQuickCraft();
        return true;
    }

    private Slot blueprintSlot(Position position) {
        return new SlotItemHandler(blueprints, 0, position.x(), position.y()) {

            @Override
            public boolean isActive() {
                return !position.equals(PlayerInventorySlots.Layout.HIDDEN);
            }

            @Override
            public void setChanged() {
                blueprints.markChanged();
            }
        };
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        Slot slot = slots.get(index);
        if (!slot.hasItem() || !slot.mayPickup(player)) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack before = stack.copy();
        if (index == 36) {
            if (!moveItemStackTo(stack, 0, 36, false)) {
                return ItemStack.EMPTY;
            }
        } else {
            if (stack.getItem() instanceof MachineBlueprintItem && slots.get(36).mayPlace(stack)) {
                moveItemStackTo(stack, 36, 37, false);
            }
            if (!stack.isEmpty()) {
                if (index < 27) {
                    moveItemStackTo(stack, 27, 36, false);
                } else {
                    moveItemStackTo(stack, 0, 27, false);
                }
            }
        }
        if (stack.getCount() == before.getCount()) {
            return ItemStack.EMPTY;
        }
        slot.setByPlayer(stack.isEmpty() ? ItemStack.EMPTY : stack);
        slot.onTake(player, stack);

        return before;
    }
}
