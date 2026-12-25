package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import org.jetbrains.annotations.Nullable;

import java.util.function.IntFunction;

/**
 * The configured prefix accepts items. Occupied tail slots remain installed, so
 * the bus's own payment lease must still be able to change their durability and
 * item data. Only the extraction-limited view escapes to menu and automation.
 */
final class UpgradeBusInventory implements IItemHandlerModifiable {

    private static final Runnable QUIET = () -> {};
    private final int writableSlots;
    private final IntFunction<TransactionalItemStackHandler> factory;
    private TransactionalItemStackHandler storage;

    UpgradeBusInventory(int writableSlots, Runnable threadCheck, Runnable beforeWrite, Runnable changed) {
        if (writableSlots < 1 || writableSlots > UpgradeBusTier.MAX_SLOTS) {
            throw new IllegalArgumentException("Invalid upgrade bus slot count");
        }
        this.writableSlots = writableSlots;
        // Track vanilla's in-place stack merges for Slot.setChanged().
        factory = size -> new TransactionalItemStackHandler(size, 64, threadCheck, beforeWrite, changed, false, QUIET);
        storage = factory.apply(writableSlots);
    }

    int writableSlots() {
        return writableSlots;
    }

    CompoundTag save(HolderLookup.Provider registries) {
        return storage.serializeNBT(registries);
    }

    /**
     * Called under the bus load guard, after validating bindings and custom data.
     */
    void restore(HolderLookup.Provider registries, @Nullable CompoundTag data) {
        if (storage.isInTransaction()) {
            throw new IllegalStateException("Upgrade bus inventory is busy");
        }
        if (data == null) {
            storage = factory.apply(writableSlots);
            return;
        }
        if (!data.contains("Items", Tag.TAG_LIST)) {
            throw new IllegalArgumentException("Missing upgrade bus item list");
        }
        var staged = new TransactionalItemStackHandler(writableSlots, QUIET, QUIET, QUIET);
        staged.deserializeConfiguredSlots(registries, data, UpgradeBusTier.MAX_SLOTS, UpgradeBusTier.MAX_SLOTS);
        var contents = NonNullList.withSize(staged.getSlots(), ItemStack.EMPTY);
        for (int slot = 0; slot < contents.size(); slot++) {
            contents.set(slot, staged.getStackInSlot(slot));
        }
        var restored = factory.apply(contents.size());
        try (var lease = restored.acquire()) {
            lease.replacePrepared(contents);
            lease.resolve(true);
        }
        storage = restored;
    }

    boolean isInTransaction() {
        return storage.isInTransaction();
    }

    TransactionalItemStackHandler.Lease acquirePayment(NonNullList<ItemStack> contents) {
        var lease = reservePayment(contents);
        lease.replacePrepared(contents);
        return lease;
    }

    TransactionalItemStackHandler.Lease reservePayment(NonNullList<ItemStack> contents) {
        if (contents.size() != getSlots()) {
            throw new IllegalArgumentException("Upgrade payment slot count differs");
        }
        for (int slot = writableSlots; slot < contents.size(); slot++) {
            var before = storage.getStackInSlot(slot);
            var after = contents.get(slot);
            if (!after.isEmpty() && (!after.is(before.getItem()) || after.getCount() > before.getCount())) {
                throw new IllegalArgumentException("Upgrade payment cannot insert into a retained slot");
            }
        }
        return storage.acquire();
    }

    void menuSlotChanged(int slot) {
        storage.menuSlotChanged(slot);
    }

    @Override
    public int getSlots() {
        return storage.getSlots();
    }

    @Override
    public ItemStack getStackInSlot(int slot) {
        var stack = storage.getStackInSlot(slot);

        return slot < writableSlots ? stack : stack.copy();
    }

    @Override
    public int getSlotLimit(int slot) {
        return slot < writableSlots ? storage.getSlotLimit(slot) : storage.getStackInSlot(slot).getCount();
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        return storage.isItemValid(slot, stack) && slot < writableSlots;
    }

    @Override
    public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        return isItemValid(slot, stack) ? storage.insertItem(slot, stack, simulate) : stack;
    }

    @Override
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        return amount > 0 ? storage.extractItem(slot, amount, simulate) : ItemStack.EMPTY;
    }

    @Override
    public void setStackInSlot(int slot, ItemStack stack) {
        if (slot >= writableSlots && !stack.isEmpty()) {
            var current = storage.getStackInSlot(slot);
            if (!ItemStack.isSameItemSameComponents(current, stack) || stack.getCount() > current.getCount()) {
                throw new IllegalArgumentException("Retained upgrades can only be removed");
            }
            stack = stack.copy();
        }
        storage.setStackInSlot(slot, stack);
    }
}
