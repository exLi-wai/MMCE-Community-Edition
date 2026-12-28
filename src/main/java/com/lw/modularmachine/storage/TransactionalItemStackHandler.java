package com.lw.modularmachine.storage;

import com.lw.modularmachine.api.component.BlockEntityComponent.PreparedLoad;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.ItemStackHandler;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Objects;

/**
 * Owned inventory: no callbacks while swapping prepared contents; ordinary APIs
 * reject reentry.
 */
public final class TransactionalItemStackHandler extends ItemStackHandler {

    private final Runnable threadCheck;
    private final Runnable beforeWrite;
    private final Runnable changed;
    private final int slotLimit;
    private final int writableSlots;
    private final boolean watchInputSpace;
    private final @Nullable Runnable onTransferAvailable;
    private int @Nullable [] observedCounts;
    private Lease active;

    public TransactionalItemStackHandler(int size, Runnable threadCheck, Runnable beforeWrite, Runnable changed) {
        this(size, 64, threadCheck, beforeWrite, changed);
    }

    public TransactionalItemStackHandler(int size, int slotLimit, Runnable threadCheck, Runnable beforeWrite, Runnable changed) {
        this(size, slotLimit, threadCheck, beforeWrite, changed, false, null);
    }

    public TransactionalItemStackHandler(int size, int slotLimit, Runnable threadCheck, Runnable beforeWrite, Runnable changed, boolean watchInputSpace, @Nullable Runnable onTransferAvailable) {
        super(size);
        if (slotLimit < 1) {
            throw new IllegalArgumentException("Invalid owned slot capacity");
        }
        this.slotLimit = slotLimit;
        writableSlots = size;
        this.threadCheck = threadCheck;
        this.beforeWrite = beforeWrite;
        this.changed = changed;
        this.watchInputSpace = watchInputSpace;
        this.onTransferAvailable = onTransferAvailable;
        this.observedCounts = onTransferAvailable == null ? null : new int[size];
    }

    private void readAllowed() {
        threadCheck.run();
        if (active != null) {
            throw new IllegalStateException("Inventory is in an atomic recipe transaction");
        }
    }

    private void writeAllowed() {
        readAllowed();
        beforeWrite.run();
    }

    public boolean isInTransaction() {
        threadCheck.run();
        return active != null;
    }

    /**
     * Average physical slot fullness; retained extraction-only slots keep their
     * original stack capacity.
     */
    public double committedFillRatio() {
        threadCheck.run();
        var contents = active == null ? stacks : active.before;
        double fill = 0;
        for (var stack : contents) {
            if (!stack.isEmpty()) {
                int capacity = Math.min(slotLimit, stack.getMaxStackSize());
                fill += Math.min(1.0, (double) stack.getCount() / capacity);
            }
        }
        return contents.isEmpty() ? 0 : fill / contents.size();
    }

    @Override
    public int getSlots() {
        readAllowed();
        return super.getSlots();
    }

    @Override
    public ItemStack getStackInSlot(int slot) {
        readAllowed();
        return super.getStackInSlot(slot);
    }

    @Override
    public int getSlotLimit(int slot) {
        readAllowed();
        return slot < writableSlots ? slotLimit : stacks.get(slot).getCount();
    }

    /** Configured receiving slots; retained tail slots are extraction-only. */
    public int writableSlots() {
        readAllowed();
        return writableSlots;
    }

    public boolean bulk() {
        return slotLimit > 64;
    }

    @Override
    protected int getStackLimit(int slot, ItemStack stack) {
        return bulk() ? getSlotLimit(slot) : super.getStackLimit(slot, stack);
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        readAllowed();
        return slot < writableSlots && super.isItemValid(slot, stack);
    }

    @Override
    public void setSize(int size) {
        writeAllowed();
        if (size != stacks.size()) {
            throw new IllegalArgumentException("Owned item bus has a fixed slot count");
        }
        super.setSize(size);
        recordAllSlotCounts();
    }

    @Override
    public void setStackInSlot(int slot, ItemStack stack) {
        writeAllowed();
        requireRetainedChange(slot, stacks.get(slot), stack);
        super.setStackInSlot(slot, stack);
    }

    @Override
    public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (simulate) {
            readAllowed();
        } else {
            writeAllowed();
        }
        validateSlotIndex(slot);
        return slot < writableSlots ? super.insertItem(slot, stack, simulate) : stack;
    }

    @Override
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (simulate) {
            readAllowed();
        } else {
            writeAllowed();
        }
        return super.extractItem(slot, amount, simulate);
    }

    @Override
    public CompoundTag serializeNBT(HolderLookup.Provider registries) {
        readAllowed();
        if (bulk()) {
            var data = new CompoundTag();
            data.putInt("Size", stacks.size());
            var entries = new ListTag();
            for (int index = 0; index < stacks.size(); index++) {
                var stack = stacks.get(index);
                if (!stack.isEmpty()) {
                    var entry = new CompoundTag();
                    entry.putInt("Slot", index);
                    entry.putInt("Amount", stack.getCount());
                    entry.put("Prototype", stack.copyWithCount(1).save(registries));
                    entries.add(entry);
                }
            }
            data.put("BulkItems", entries);
            return data;
        }
        return super.serializeNBT(registries);
    }

    /**
     * Restores a configurable ordinary bus only at its load boundary. Parse before
     * replacing contents, retain occupied slots beyond the new setting up to the
     * saved-format bound and never resize while a lease is active. The slot indices
     * remain stable until reload.
     */
    public void deserializeConfiguredSlots(HolderLookup.Provider registries, CompoundTag data, int maximumWritableSlots, int maximumSavedSlots) {
        writeAllowed();
        int savedSlots = data.getInt("Size");
        if (slotLimit != 64 || writableSlots < 1 || writableSlots > maximumWritableSlots || maximumSavedSlots < maximumWritableSlots || !data.contains("Size", Tag.TAG_INT) || savedSlots < 1 || savedSlots > maximumSavedSlots || data.contains("BulkItems") || data.contains("Items") && !data.contains("Items", Tag.TAG_LIST)) {
            throw new IllegalArgumentException("Invalid configured item bus inventory");
        }
        var raw = data.get("Items");
        if (raw instanceof ListTag list && !list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Item slots require compound entries");
        }
        var entries = data.getList("Items", Tag.TAG_COMPOUND);
        if (entries.size() > savedSlots) {
            throw new IllegalArgumentException("Too many saved item slots");
        }
        var loaded = NonNullList.withSize(Math.max(writableSlots, savedSlots), ItemStack.EMPTY);
        var occupied = new BitSet(savedSlots);
        int retainedSlots = writableSlots;
        for (int index = 0; index < entries.size(); index++) {
            var entry = entries.getCompound(index);
            int slot = entry.getInt("Slot");
            if (!entry.contains("Slot", Tag.TAG_INT) || slot < 0 || slot >= savedSlots || occupied.get(slot)) {
                throw new IllegalArgumentException("Invalid or duplicate saved item slot");
            }
            occupied.set(slot);
            var stack = ItemStack.parse(registries, entry)
                    .orElseThrow(() -> new IllegalArgumentException("Invalid saved item stack"));
            if (stack.isEmpty() || stack.getCount() > Math.min(slotLimit, stack.getMaxStackSize())) {
                throw new IllegalArgumentException("Saved item stack exceeds its slot limit");
            }
            loaded.set(slot, stack);
            retainedSlots = Math.max(retainedSlots, slot + 1);
        }
        var restored = NonNullList.withSize(retainedSlots, ItemStack.EMPTY);
        for (int slot = 0; slot < retainedSlots; slot++) {
            restored.set(slot, loaded.get(slot));
        }
        stacks = restored;
        onLoad();
        changed.run();
    }

    /** Decode with no live slot callbacks. Missing contents also discard the retained tail. */
    public PreparedLoad prepareLoad(HolderLookup.Provider registries, @Nullable CompoundTag data, int retainedLimit) {
        readAllowed();
        Runnable quiet = () -> {};
        var staged = new TransactionalItemStackHandler(writableSlots, slotLimit, threadCheck, quiet, quiet);
        if (data != null) {
            if (retainedLimit == 0 && data.getInt("Size") != writableSlots) {
                throw new IllegalArgumentException("Saved item slot count differs");
            }
            if (slotLimit == 64) {
                staged.deserializeConfiguredSlots(registries, data, writableSlots, Math.max(writableSlots, retainedLimit));
            } else {
                staged.deserializeNBT(registries, data);
            }
        }
        var counts = observedCounts == null ? null : Arrays.copyOf(observedCounts, staged.stacks.size());
        boolean wake = false;
        if (counts != null) {
            for (int slot = 0; slot < counts.length; slot++) {
                int count = staged.stacks.get(slot).getCount();
                wake |= transferAvailable(slot, counts[slot], count);
                counts[slot] = count;
            }
        }
        return new PreparedLoad(() -> {
            writeAllowed();
            stacks = staged.stacks;
            observedCounts = counts;
        }, wake ? onTransferAvailable : quiet);
    }

    private void requireRetainedChange(int slot, ItemStack before, ItemStack after) {
        if (slot >= writableSlots && !after.isEmpty() && (before.isEmpty() || !ItemStack.isSameItemSameComponents(before, after) || after.getCount() > before.getCount())) {
            throw new IllegalArgumentException("Retained item slots only allow extraction");
        }
    }

    @Override
    public void deserializeNBT(HolderLookup.Provider registries, CompoundTag data) {
        writeAllowed();
        if (bulk()) {
            if (data.getInt("Size") != stacks.size() || !data.contains("BulkItems", Tag.TAG_LIST)) {
                throw new IllegalArgumentException("Invalid bulk inventory");
            }
            var contents = NonNullList.withSize(stacks.size(), ItemStack.EMPTY);
            var raw = (ListTag) data.get("BulkItems");
            if (!raw.isEmpty() && raw.getElementType() != Tag.TAG_COMPOUND) {
                throw new IllegalArgumentException("Bulk items require compound entries");
            }
            var entries = data.getList("BulkItems", Tag.TAG_COMPOUND);
            if (entries.size() > stacks.size()) {
                throw new IllegalArgumentException("Too many bulk slots");
            }
            for (int index = 0; index < entries.size(); index++) {
                var entry = entries.getCompound(index);
                int slot = entry.getInt("Slot");
                int amount = entry.getInt("Amount");
                if (!entry.contains("Slot", Tag.TAG_INT) || !entry.contains("Amount", Tag.TAG_INT) || slot < 0 || slot >= stacks.size() || amount <= 0 || amount > slotLimit || !contents.get(slot).isEmpty()) {
                    throw new IllegalArgumentException("Invalid bulk slot");
                }
                var stack = ItemStack.parse(registries, entry.getCompound("Prototype"))
                        .orElseThrow(() -> new IllegalArgumentException("Invalid bulk item prototype"));
                contents.set(slot, stack.copyWithCount(amount));
            }
            stacks = contents;
            onLoad();
            changed.run();
            return;
        }
        super.deserializeNBT(registries, data);
    }

    @Override
    protected void onContentsChanged(int slot) {
        if (recordSlotCount(slot)) {
            onTransferAvailable.run();
        }
        changed.run();
    }

    /**
     * Vanilla menu moves can change a live stack's count before calling
     * Slot.setChanged().
     */
    public void menuSlotChanged(int slot) {
        if (observedCounts != null && observedCounts[slot] != stacks.get(slot).getCount()) {
            writeAllowed();
            onContentsChanged(slot);
        }
    }

    private boolean recordSlotCount(int slot) {
        if (observedCounts == null) {
            return false;
        }
        int previous = observedCounts[slot];
        int count = stacks.get(slot).getCount();
        observedCounts[slot] = count;
        return transferAvailable(slot, previous, count);
    }

    private boolean transferAvailable(int slot, int previous, int count) {
        return watchInputSpace ? slot < writableSlots && count < previous : count > previous;
    }

    @Override
    protected void onLoad() {
        super.onLoad();
        recordAllSlotCounts();
    }

    private void recordAllSlotCounts() {
        if (observedCounts == null) {
            return;
        }
        if (observedCounts.length != stacks.size()) {
            observedCounts = Arrays.copyOf(observedCounts, stacks.size());
        }
        boolean available = false;
        for (int slot = 0; slot < stacks.size(); slot++) {
            available |= recordSlotCount(slot);
        }
        if (available) {
            onTransferAvailable.run();
        }
    }

    /**
     * Caller prepares detached stacks before acquiring any lease. Only plain field
     * swaps follow.
     */
    public Lease acquire() {
        readAllowed();
        active = new Lease(stacks);
        return active;
    }

    /** The sealed owner may need one wakeup even if this lease rolls back. */
    public boolean deferUntilResolved(Runnable wakeup) {
        threadCheck.run();
        if (active == null) {
            return false;
        }
        if (active.wakeup != null) {
            throw new IllegalStateException("Inventory lease already has a pending wakeup");
        }
        active.wakeup = Objects.requireNonNull(wakeup);
        return true;
    }

    public final class Lease implements AutoCloseable {

        private Runnable wakeup;

        private final NonNullList<ItemStack> before;
        private int preparedSlot = -1;
        private ItemStack preparedStack;
        private boolean resolved;

        private Lease(NonNullList<ItemStack> before) {
            this.before = before;
        }

        private void check() {
            threadCheck.run();
            if (resolved || active != this) {
                throw new IllegalStateException("Stale inventory lease");
            }
        }

        public void replacePrepared(NonNullList<ItemStack> contents) {
            check();
            if (preparedSlot >= 0 || contents == null || contents.size() != before.size()) {
                throw new IllegalArgumentException("Prepared slot count differs");
            }
            for (int slot = writableSlots; slot < before.size(); slot++) {
                requireRetainedChange(slot, before.get(slot), contents.get(slot));
            }
            stacks = contents;
        }

        /** Defer a single-slot write until commit, without copying the whole bus. */
        public void replaceSlot(int slot, ItemStack stack) {
            check();
            if (stacks != before || preparedSlot >= 0) {
                throw new IllegalStateException("Cannot mix prepared inventory writes");
            }
            requireRetainedChange(slot, before.get(slot), stack);
            preparedSlot = slot;
            preparedStack = stack;
        }

        public void resolve(boolean commit) {
            check();
            if (commit && preparedSlot >= 0) {
                stacks.set(preparedSlot, preparedStack);
            } else if (!commit) {
                stacks = before;
            }
            active = null;
            resolved = true;
            if (wakeup != null) {
                wakeup.run();
                wakeup = null;
            }
            if (commit && preparedSlot >= 0 && recordSlotCount(preparedSlot)) {
                onTransferAvailable.run();
            } else if (commit && stacks != before) {
                recordAllSlotCounts();
            }
        }

        @Override
        public void close() {
            if (!resolved) {
                resolve(false);
            }
        }
    }
}
