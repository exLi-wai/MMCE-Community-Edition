package com.lw.modularmachine.menu;

import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Internal shared legacy player slot order and shift-click destinations. */
public final class PlayerInventorySlots {

    public static final SlotPlan PLAYER_ONLY = new SlotPlan(List.of(
            new SlotPlan.Segment(0, 27, SlotSemantic.PLAYER_INVENTORY, 27, new SlotPlan.Route(27, 36, false)),
            new SlotPlan.Segment(27, 36, SlotSemantic.PLAYER_HOTBAR, 36, new SlotPlan.Route(0, 27, false))));

    /** The top-left of the 16px contents, in menu-local pixels. */
    public record Position(int x, int y) {}

    /** Client-only slot views. Slot coordinates are final, but their backing stores never move. */
    public static final class Layout {

        public static final Position HIDDEN = new Position(-10000, -10000);
        private Map<Integer, Position> visible;

        public boolean mapped() {
            return visible != null;
        }

        public boolean active(int index) {
            return mapped() && visible.containsKey(index);
        }

        /** For replicas backed entirely by vanilla containers, including their internal slots. */
        public boolean publishContainers(List<Slot> slots, Map<Integer, Position> next) {
            return publish(slots, next, (index, point) -> containerSlot(slots.get(index), point));
        }

        public boolean publish(List<Slot> slots, Map<Integer, Position> next, BiFunction<Integer, Position, Slot> machineSlot) {
            return publish(slots, slots.size() - 36, next, machineSlot);
        }

        public boolean publish(List<Slot> slots, int firstPlayer, Map<Integer, Position> next, BiFunction<Integer, Position, Slot> machineSlot) {
            if (next.equals(visible)) {
                return false;
            }
            var snapshot = Map.copyOf(next);
            var changed = new HashSet<>(snapshot.keySet());
            if (!mapped()) {
                for (int i = 0; i < slots.size(); i++) {
                    changed.add(i);
                }
            } else {
                changed.addAll(visible.keySet());
            }
            var replacements = new HashMap<Integer, Slot>();
            for (int index : changed) {
                if (index < 0 || index >= slots.size()) {
                    throw new IllegalArgumentException("Unexpected visual slot " + index);
                }
                var point = snapshot.get(index);
                if (point == null) {
                    point = HIDDEN;
                } else if (point.x() < 1 || point.y() < 1) {
                    throw new IllegalArgumentException("Invalid visual slot position");
                }
                var old = slots.get(index);
                if (old.x == point.x() && old.y == point.y()) {
                    continue;
                }
                var replacement = index >= firstPlayer && index < firstPlayer + 36 ? containerSlot(old, point) : machineSlot.apply(index, point);
                replacement.index = index;
                replacements.put(index, replacement);
            }
            // No factories or validation run after this point. The caller owns the client thread.
            replacements.forEach(slots::set);
            visible = snapshot;

            return !replacements.isEmpty();
        }

        private static Slot containerSlot(Slot old, Position point) {
            return new Slot(old.container, old.getContainerSlot(), point.x(), point.y()) {

                @Override
                public boolean isActive() {
                    return !point.equals(HIDDEN);
                }
            };
        }
    }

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
