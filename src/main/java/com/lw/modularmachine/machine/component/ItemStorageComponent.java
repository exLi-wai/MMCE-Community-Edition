package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.StorageHost;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Owns fixed, bulk or resizable item slots and the restricted external view.
 */
public final class ItemStorageComponent extends StorageComponent implements RemovalDrops, StorageComponent.ComparatorSource {

    private final TransactionalItemStackHandler inventory;
    private final IItemHandler capability;
    private final HatchInventory hatchInventory = new HatchInventory();
    private MenuInventory menuInventory;
    private final int retainedLimit;
    // Leases lock inventory reads but never change the physical layout.
    private int layoutSlots;

    int layoutSlots() {
        checkThread();
        return layoutSlots;
    }

    public ItemStorageComponent(StorageHost host, String key, int slots, int slotLimit, StorageAccess access) {
        this(host, key, slots, slotLimit, access, 0, null);
    }

    ItemStorageComponent(StorageHost host, String key, int slots, int slotLimit, StorageAccess access, int retainedLimit, @Nullable Runnable onTransferAvailable) {
        super(host, key, access);
        if (slots < 1 || retainedLimit != 0 && (slotLimit != 64 || slots > retainedLimit)) {
            throw new IllegalArgumentException("Invalid item storage layout");
        }
        this.retainedLimit = retainedLimit;
        layoutSlots = slots;
        inventory = new TransactionalItemStackHandler(
                slots,
                slotLimit,
                this::checkThread,
                this::beforeWrite,
                this::changed,
                access.acceptsInput(),
                onTransferAvailable);
        capability = new IItemHandler() {

            @Override
            public int getSlots() {
                return !available() ? 0 : inventory.getSlots();
            }

            @Override
            public ItemStack getStackInSlot(int slot) {
                return !available() ? ItemStack.EMPTY : hatchInventory.getStackInSlot(slot);
            }

            @Override
            public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
                if (!access.acceptsInput() || !canTransfer()) {
                    return stack;
                }
                return inventory.insertItem(slot, simulate ? stack : stack.copy(), simulate);
            }

            @Override
            public ItemStack extractItem(int slot, int amount, boolean simulate) {
                return canTransfer() && (access.allowsOutput() || slot >= inventory.writableSlots()) ? inventory
                        .extractItem(slot, amount, simulate) : ItemStack.EMPTY;
            }

            @Override
            public int getSlotLimit(int slot) {
                return !available() ? 0 : inventory.getSlotLimit(slot);
            }

            @Override
            public boolean isItemValid(int slot, ItemStack stack) {
                return access.acceptsInput() && available() && inventory.isItemValid(slot, stack);
            }
        };
    }

    HatchInventory inventory() {
        return hatchInventory;
    }

    MenuInventory menuInventory() {
        if (menuInventory == null) {
            menuInventory = new MenuInventory();
        }
        return menuInventory;
    }

    /**
     * Reads return copies. Slot replacements use the recipe lease checks.
     */
    public final class HatchInventory {

        private HatchInventory() {}

        public int getSlots() {
            return inventory.getSlots();
        }

        public int writableSlots() {
            return inventory.writableSlots();
        }

        public boolean bulk() {
            return inventory.bulk();
        }

        public int getSlotLimit(int slot) {
            return inventory.getSlotLimit(slot);
        }

        public ItemStack getStackInSlot(int slot) {
            return inventory.getStackInSlot(slot).copy();
        }

        public void setStackInSlot(int slot, ItemStack stack) {
            checkThread();
            long expected = revision();
            var replacement = stack.copy();
            try (var lease = acquire(expected)) {
                lease.replaceSlot(slot, replacement);
                lease.resolve(true);
                lease.publish();
            }
        }
    }

    /**
     * Only the hatch menu edits live stacks before {@code Slot.setChanged()}.
     */
    public final class MenuInventory implements IItemHandlerModifiable {

        private final int slots = inventory.getSlots();

        private MenuInventory() {}

        public boolean currentLayout() {
            return !removing && this == menuInventory;
        }

        @Override
        public int getSlots() {
            return slots;
        }

        @Override
        public int getSlotLimit(int slot) {
            return currentLayout() ? inventory.getSlotLimit(slot) : 0;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return currentLayout() && inventory.isItemValid(slot, stack);
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            // Vanilla can read slots for synchronization before checking stillValid.
            return currentLayout() ? inventory.getStackInSlot(slot) : ItemStack.EMPTY;
        }

        @Override
        public void setStackInSlot(int slot, ItemStack stack) {
            if (!currentLayout()) {
                throw new IllegalStateException("Item menu layout has expired");
            }
            inventory.setStackInSlot(slot, stack);
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return currentLayout() ? inventory.insertItem(slot, stack, simulate) : stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            return currentLayout() ? inventory.extractItem(slot, amount, simulate) : ItemStack.EMPTY;
        }

        public void menuSlotChanged(int slot) {
            if (currentLayout()) {
                inventory.menuSlotChanged(slot);
            }
        }
    }

    private boolean removing;

    @Override
    boolean enabled() {
        return !removing && super.enabled();
    }

    /** Seal this ordinary inventory before any world callback can reenter. ME buffers travel with the block. */
    @Override
    public boolean claimRemoval() {
        if (!attachedToOwner() || inventory.bulk()) {
            return false;
        }
        removing = true;
        return true;
    }

    @Override
    public boolean deferRemoval(Runnable wakeup) {
        return inventory.deferUntilResolved(wakeup);
    }

    /** A terminal drain of the old instance. All physical slots, including retained ones, participate. */
    @Override
    public void collectRemovalDrops(List<ItemStack> drops) {
        checkThread();
        if (!removing || inTransaction()) {
            throw new IllegalStateException("Inventory removal is not ready");
        }
        int slots = inventory.getSlots();
        int start = drops.size();
        for (int slot = 0; slot < slots; slot++) {
            var stack = inventory.getStackInSlot(slot);
            if (!stack.isEmpty()) {
                drops.add(stack.copy());
            }
        }
        if (drops.size() != start) {
            // A removed store has no current world identity. The physical lease still excludes
            // provisional contents. Block removal publishes the neighbour update.
            try (var lease = inventory.acquire()) {
                lease.replacePrepared(NonNullList.withSize(slots, ItemStack.EMPTY));
                lease.resolve(true);
            }
        }
    }

    @Override
    public int comparatorSignal() {
        double fill = inventory.committedFillRatio();
        return fill > 0 ? 1 + (int) (14 * fill) : 0;
    }

    @Override
    public boolean inTransaction() {
        return inventory.isInTransaction();
    }

    public ResourceStartLeases.ItemStartLease acquire(long expectedRevision) {
        requireRevision(expectedRevision);
        beforeWrite();
        return leases.item(inventory.acquire());
    }

    public IItemHandler capability() {
        return capability;
    }

    @Override
    void writeContents(CompoundTag data, HolderLookup.Provider registries) {
        data.put("items", inventory.serializeNBT(registries));
    }

    @Override
    PreparedLoad prepareContents(CompoundTag data, HolderLookup.Provider registries) {
        var contents = inventory
                .prepareLoad(registries, data.contains("items") ? data.getCompound("items") : null, retainedLimit);
        return new PreparedLoad(() -> {
            contents.install().run();
            layoutSlots = inventory.getSlots();
            if (menuInventory != null && menuInventory.getSlots() != inventory.getSlots()) {
                menuInventory = null;
            }
        }, contents.publish());
    }
}
