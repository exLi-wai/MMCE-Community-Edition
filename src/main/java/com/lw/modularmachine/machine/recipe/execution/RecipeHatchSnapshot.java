package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchInputGroup;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.component.StorageComponent;
import com.lw.modularmachine.machine.network.pattern.PatternContainerRef;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.ItemStackSnapshots;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.ObjLongConsumer;

/**
 * Captured physical resource identity, detached values and content/version
 * fences; never a write lease.
 */
public final class RecipeHatchSnapshot {

    private final String partId;
    private final String logicalPartId;
    private final int tankIndex;
    private final int tankCount;
    private final boolean bulkItems;
    private final BlockPos position;
    private final ResourceHatchHost identity;
    private final HatchChannel channel;
    private final ResourceHatchComponent resources;
    private final ServerLevel level;
    private final HatchKind kind;
    private final long revision;
    private long inputPreparationRevision;
    private final List<ItemStack> items;
    private final BitSet occupiedInputs;
    private ItemResourceKey[] itemKeys;
    private final List<Long> itemAmounts;
    private final PatternInputSource pattern;
    private final List<PatternResourceKey> patternKeys;
    private final boolean independent;
    private final List<Integer> limits;
    private final FluidStack fluid;
    private final ChemicalStackData chemical;
    private final long energy;
    private final long energyExtractable;
    private final long energyReceivable;
    private final long capacity;
    private final long transferLimit;
    private final String selector;
    private final int inputGroup;

    RecipeHatchSnapshot(String logicalPartId, BlockPos position, ResourceHatchHost hatch, ServerLevel level, String selector, int tankIndex, int tankCount, ItemStack[] images) {
        this(logicalPartId, position, singleChannel(hatch), level, selector, tankIndex, tankCount, images);
    }

    private static HatchChannel singleChannel(ResourceHatchHost host) {
        var channels = host.hatchChannels();
        if (channels.size() != 1) {
            throw new IllegalArgumentException("A composite port requires an explicit channel");
        }
        return channels.getFirst();
    }

    RecipeHatchSnapshot(String logicalPartId, BlockPos position, HatchChannel channel, ServerLevel level, String selector, int tankIndex, int tankCount, ItemStack[] images) {
        this.logicalPartId = logicalPartId;
        this.channel = channel;
        resources = channel.resources();
        pattern = null;
        patternKeys = List.of();
        independent = false;
        // Encode every transient address, including single tanks and item buses.
        // Length framing makes arbitrary user IDs unambiguous; only logical IDs
        // persist.
        partId = logicalPartId.length() + ":" + logicalPartId + ":" + tankIndex;
        this.tankIndex = tankIndex;
        this.tankCount = tankCount;
        bulkItems = resources.kind().resource() == ResourceType.ITEM && resources.inventory().bulk();
        this.selector = ResourceSelector.require(selector);
        inputGroup = HatchInputGroup.numberFor(channel);
        this.position = position.immutable();
        identity = channel.host();
        this.level = level;
        kind = resources.kind();
        occupiedInputs = kind == HatchKind.ITEM_INPUT ? new BitSet() : null;
        revision = resources.resourceRevision();
        inputPreparationRevision = revision;
        var stacks = new ArrayList<ItemStack>();
        var slotLimits = new ArrayList<Integer>();
        if (kind.resource() == ResourceType.ITEM) {
            for (int slot = 0; slot < resources.inventory().getSlots(); slot++) {
                var live = resources.inventory().getStackInSlot(slot);
                var before = images == null ? null : images[slot];
                ItemStack captured;
                if (live.isEmpty()) {
                    captured = ItemStack.EMPTY;
                } else if (before != null && ItemStack.isSameItemSameComponents(before, live)) {
                    // Previous tickets keep their own count. Only the private, detached components
                    // are shared.
                    captured = before.getCount() == live.getCount() ? before : before.copyWithCount(live.getCount());
                } else {
                    captured = ItemStackSnapshots.detached(live, level.registryAccess());
                }
                if (images != null) {
                    images[slot] = captured;
                }
                stacks.add(captured);
                if (occupiedInputs != null && !captured.isEmpty()) {
                    occupiedInputs.set(slot);
                }
                slotLimits.add(resources.inventory().getSlotLimit(slot));
            }
        }
        items = List.copyOf(stacks);
        itemAmounts = stacks.stream().map(stack -> (long) stack.getCount()).toList();
        limits = List.copyOf(slotLimits);
        fluid = kind.resource() == ResourceType.FLUID ? resources.fluidTank(tankIndex).getFluid() : FluidStack.EMPTY;
        chemical = kind.resource() == ResourceType.CHEMICAL ? resources.chemicalTank(tankIndex)
                .getStack() : ChemicalStackData.EMPTY;
        energy = kind.resource() == ResourceType.ENERGY ? resources.energy().stored() : 0;
        energyExtractable = kind == HatchKind.ENERGY_INPUT ? resources.energy().extractableNow() : 0;
        energyReceivable = kind == HatchKind.ENERGY_OUTPUT ? resources.energy().receivableNow() : 0;
        capacity = resources.tankCapacity(tankIndex);
        transferLimit = kind.resource() == ResourceType.ENERGY ? resources.energy().transferLimit() : 0;
    }

    RecipeHatchSnapshot(PatternInputSource source, HatchKind kind, int index, boolean independent, List<ItemStack> items, List<Long> amounts, List<PatternResourceKey> keys, FluidStack fluid, ChemicalStackData chemical) {
        pattern = source;
        this.independent = independent;
        patternKeys = List.copyOf(keys);
        identity = null;
        channel = null;
        resources = null;
        level = (ServerLevel) source.provider().getLevel();
        position = source.provider().getBlockPos();
        this.kind = kind;
        selector = source.selector();
        inputGroup = InputGroup.SHARED;
        revision = source.hatchRevision(kind, independent);
        inputPreparationRevision = revision;
        logicalPartId = "pattern:" + source.provider().providerId();
        String scope = independent ? "independent" : source.container() + ":" + source.job();
        partId = logicalPartId + ":" + scope + ":" + kind + ":" + index;
        tankIndex = index;
        tankCount = 1;
        bulkItems = true;
        this.items = List.copyOf(items);
        occupiedInputs = kind == HatchKind.ITEM_INPUT ? new BitSet() : null;
        if (occupiedInputs != null) {
            for (int slot = 0; slot < items.size(); slot++) {
                if (!items.get(slot).isEmpty()) {
                    occupiedInputs.set(slot);
                }
            }
        }
        itemAmounts = List.copyOf(amounts);
        limits = items.stream().map(stack -> Integer.MAX_VALUE).toList();
        this.fluid = fluid.copy();
        this.chemical = chemical;
        energy = 0;
        energyExtractable = 0;
        energyReceivable = 0;
        capacity = kind == HatchKind.CHEMICAL_INPUT ? Long.MAX_VALUE : Integer.MAX_VALUE;
        transferLimit = 0;
    }

    public boolean patternInput() {
        return pattern != null;
    }

    public PatternInputSource patternSource() {
        return pattern;
    }

    public boolean independentPatternStorage() {
        return independent;
    }

    public PatternResourceKey patternKey(int slot) {
        return patternKeys.get(slot);
    }

    public long itemAmount(int slot) {
        return itemAmounts.get(slot);
    }

    public long fluidAmount() {
        return patternInput() && !independentPatternStorage() && kind == HatchKind.FLUID_INPUT ? pattern.resources()
                .getOrDefault(patternKey(0), 0L) : fluid.getAmount();
    }

    public Object physicalIdentity() {
        if (!patternInput()) {
            return new PhysicalTank(resources.storage(), tankIndex);
        }

        return new PatternPhysical(
                pattern.instance(),
                independent ? null : pattern.container(),
                independent ? null : pattern.job(),
                kind,
                independent || kind == HatchKind.ITEM_INPUT || patternKeys.isEmpty() ? null : patternKeys.getFirst());
    }

    /**
     * Detached reservation address; a pending cursor must not retain a live hatch.
     */
    public Object detachedPhysicalIdentity() {
        return patternInput() ? physicalIdentity() : new WeakPhysicalTank(resources.storage(), tankIndex);
    }

    private record StoredItem(UUID instance, PatternContainerRef container, UUID job, PatternResourceKey resource) {}

    /**
     * Exact detached address. The virtual array index never identifies a delivered
     * key.
     */
    public Object detachedItemStorage(int slot) {
        if (pattern == null) {
            return detachedPhysicalIdentity();
        }
        return independent ? new StoredItem(pattern.instance(), null, null, null) : new StoredItem(
                pattern.instance(),
                pattern.container(),
                pattern.job(),
                patternKeys.get(slot));
    }

    private static final class WeakPhysicalTank {

        private final WeakReference<StorageComponent> storage;
        private final int tank;
        private final int hash;

        private WeakPhysicalTank(StorageComponent storage, int tank) {
            this.storage = new WeakReference<>(storage);
            this.tank = tank;
            hash = 31 * System.identityHashCode(storage) + tank;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof WeakPhysicalTank address && tank == address.tank && storage.get() != null && storage.get() == address.storage.get();
        }
    }

    /**
     * View shape only; live versions and contents are checked by the ticket proof.
     */
    boolean samePreparationView(RecipeHatchSnapshot other) {
        return other != null && pattern == other.pattern && sameViewShape(other);
    }

    /**
     * Physical address topology only; no inventory image or capacity is compared.
     */
    boolean sameResourcePreparationView(RecipeHatchSnapshot other) {
        return other != null && pattern == null && other.pattern == null && sameViewShape(other) && (kind.resource() != ResourceType.ITEM || items.size() == other.items.size());
    }

    /**
     * A selected item witness still needs the fresh ticket's exact quantities and
     * final commit proof.
     */
    boolean samePaymentView(RecipeHatchSnapshot other) {
        return other != null && sameViewShape(other) && (pattern == other.pattern || pattern != null && pattern.samePaymentScope(other.pattern));
    }

    private boolean sameViewShape(RecipeHatchSnapshot other) {
        return identity == other.identity && channel == other.channel && resources == other.resources && level == other.level && partId.equals(other.partId) && logicalPartId.equals(other.logicalPartId) && kind == other.kind && position.equals(other.position) && tankIndex == other.tankIndex && tankCount == other.tankCount && bulkItems == other.bulkItems && inputGroup == other.inputGroup && independent == other.independent && patternKeys.equals(other.patternKeys) && selector.equals(other.selector);
    }

    private record PatternPhysical(
                                   UUID instance,
                                   PatternContainerRef container,
                                   UUID job,
                                   HatchKind kind,
                                   PatternResourceKey resource) {}

    private record PhysicalTank(StorageComponent storage, int tank) {}

    public String partId() {
        return partId;
    }

    public String logicalPartId() {
        return logicalPartId;
    }

    public int tankIndex() {
        return tankIndex;
    }

    public boolean bulkItems() {
        return bulkItems;
    }

    public String selector() {
        return selector;
    }

    public int inputGroup() {
        return inputGroup;
    }

    public BlockPos position() {
        return position;
    }

    public HatchKind kind() {
        return kind;
    }

    public long revision() {
        return revision;
    }

    public List<ItemStack> items() {
        ServerThreadGuard.require(level, "Recipe resource access");
        return items.stream().map(stack -> ItemStackSnapshots.detached(stack, level.registryAccess())).toList();
    }

    public int itemSlotCount() {
        ServerThreadGuard.require(level, "Recipe resource access");
        return items.size();
    }

    /**
     * Sparse traversal of the detached image. Virtual sources keep their original
     * slot order.
     */
    public int nextInputSlot(int from) {
        ServerThreadGuard.require(level, "Recipe resource access");
        return occupiedInputs == null ? (from < items.size() ? from : -1) : occupiedInputs.nextSetBit(from);
    }

    /**
     * Internal, read-only final choice fence. The immutable original revision is
     * per hatch. Ignore stock losses here: the selected physical witness is still
     * validated separately by the starter. New members can change allocation even
     * if the aggregate amount of a tag did not change.
     */
    public boolean selectionCurrent(Set<ItemResourceKey> outputs, ObjLongConsumer<ItemResourceKey> gains) {
        ServerThreadGuard.require(level, "Recipe resource access");
        if (pattern != null) {
            return pattern.current();
        }
        if (!preparationContextCurrent(level)) {
            return false;
        }
        if (resources.resourceRevision() == revision) {
            return true;
        }
        long observed = resources.resourceRevision();
        if (kind == HatchKind.ITEM_INPUT) {
            for (int slot = 0; slot < items.size(); slot++) {
                var current = resources.inventory().getStackInSlot(slot);
                if (current.isEmpty()) {
                    continue;
                }
                if (!ItemStack.isSameItemSameComponents(items.get(slot), current)) {
                    // Treat a newly occupied slot or a different component variant as a
                    // gain of the entire new stack. Loss of the old key is checked by the
                    // selected physical payment witness.
                    gains.accept(ItemResourceKey.of(current, level.registryAccess()).withSelector(selector), current.getCount());
                    continue;
                }
                long gain = current.getCount() - itemAmount(slot);
                if (gain > 0) {
                    gains.accept(itemKey(slot), gain);
                }
            }
            return sameItemPreparationStamp(level, observed);
        }
        return kind == HatchKind.ITEM_OUTPUT ? matchesOutputPreparation(level, outputs) && sameItemPreparationStamp(level, observed) : samePreparationStamp(level);
    }

    /**
     * Exact immutable key of a captured slot, including its selector; empty slots
     * have no key.
     */
    public ItemResourceKey itemKey(int slot) {
        ServerThreadGuard.require(level, "Recipe resource access");
        var stack = items.get(slot);
        if (stack.isEmpty()) {
            return null;
        }
        if (itemKeys == null) {
            itemKeys = new ItemResourceKey[items.size()];
        }
        if (itemKeys[slot] == null) {
            itemKeys[slot] = ItemResourceKey.fromSnapshot(stack, selector);
        }
        return itemKeys[slot];
    }

    /** Retain the physical component key for item-only deductions. */
    public ItemResourceKey matchingItemKey(int slot, ItemResourceKey required) {
        if (!selector.equals(required.selector()) || !matchesItem(slot, required)) {
            return null;
        }
        return required.ignoresComponents() ? itemKey(slot) : required;
    }

    boolean matchesItem(int slot, ItemResourceKey key) {
        ServerThreadGuard.require(level, "Recipe resource access");
        return key.matches(items.get(slot));
    }

    ItemStack copyItem(int slot) {
        ServerThreadGuard.require(level, "Recipe resource access");
        return ItemStackSnapshots.detached(items.get(slot), level.registryAccess());
    }

    boolean hasItemType(int slot, Set<Item> itemsAllowed) {
        ServerThreadGuard.require(level, "Recipe resource access");
        return itemsAllowed.contains(items.get(slot).getItem());
    }

    public NonNullList<ItemStack> copyItemContents() {
        ServerThreadGuard.require(level, "Recipe resource access");
        var copy = NonNullList.withSize(items.size(), ItemStack.EMPTY);
        for (int slot = 0; slot < items.size(); slot++) {
            copy.set(slot, ItemStackSnapshots.detached(items.get(slot), level.registryAccess()));
        }
        return copy;
    }

    public List<Integer> slotLimits() {
        return limits;
    }

    public FluidStack fluid() {
        return fluid.copy();
    }

    public ChemicalStackData chemical() {
        return chemical;
    }

    public long energy() {
        return energy;
    }

    public long energyExtractable() {
        return energyExtractable;
    }

    public long energyReceivable() {
        return energyReceivable;
    }

    public long capacity() {
        return capacity;
    }

    public long transferLimit() {
        return transferLimit;
    }

    ResourceHatchHost identity() {
        return identity;
    }

    ResourceHatchComponent resources() {
        return resources;
    }

    boolean sameLiveStamp(ServerLevel level) {
        if (pattern != null) {
            return pattern.current();
        }
        return sameLiveIdentity(level) && resources.resourceRevision() == revision;
    }

    private boolean sameLiveIdentity(ServerLevel level) {
        return this.level == level && HatchResourceAccess.current(level, position, identity, channel, resources) && resources.kind() == kind && (kind.resource() != ResourceType.ITEM || resources.inventory().bulk() == bulkItems) && HatchInputGroup.numberFor(channel) == inputGroup;
    }

    /**
     * Detached planning retains its addresses across stock, component and capacity
     * changes. This is not a content proof or permission to acquire a lease.
     */
    boolean preparationContextCurrent(ServerLevel level) {
        if (pattern != null) {
            return pattern.contextCurrent();
        }
        if (!sameLiveIdentity(level) || resources.resourceTransactionInProgress()) {
            return false;
        }
        if (kind.resource() == ResourceType.ITEM) {
            return resources.inventory().getSlots() == items.size();
        }
        if (kind.resource() == ResourceType.FLUID) {
            return resources.fluids().count() == tankCount;
        }
        return kind.resource() != ResourceType.CHEMICAL || resources.chemicals().count() == tankCount;
    }

    boolean preparationContextStampCurrent(ServerLevel level) {
        return pattern == null ? preparationContextCurrent(level) : pattern.contextStampCurrent();
    }

    boolean samePreparationStamp(ServerLevel level) {
        if (pattern == null && kind == HatchKind.ITEM_INPUT) {
            return sameItemPreparationStamp(level, inputPreparationRevision) || matchesInputPreparation(level);
        }
        if (pattern != null || kind.resource() != ResourceType.ENERGY) {
            return sameLiveStamp(level);
        }
        return sameLiveIdentity(level) && !resources.resourceTransactionInProgress() && capacity == resources.energy().capacity() && transferLimit == resources.energy().transferLimit();
    }

    boolean matchesPreparation(ServerLevel level) {
        if (pattern == null && kind == HatchKind.ITEM_INPUT) {
            return matchesInputPreparation(level);
        }
        return kind.resource() == ResourceType.ENERGY ? samePreparationStamp(level) : matches(level);
    }

    boolean samePreparationStamp(ServerLevel level, Set<ItemResourceKey> outputKeys) {
        return kind == HatchKind.ITEM_OUTPUT && outputKeys != null ? matchesOutputPreparation(level, outputKeys) : samePreparationStamp(level);
    }

    boolean matchesPreparation(ServerLevel level, Set<ItemResourceKey> outputKeys) {
        return kind == HatchKind.ITEM_OUTPUT && outputKeys != null ? matchesOutputPreparation(level, outputKeys) : matchesPreparation(level);
    }

    /** Callback-free final stamp for one semantic item validation invocation. */
    boolean sameItemPreparationStamp(ServerLevel level, long liveRevision) {
        return (kind == HatchKind.ITEM_INPUT || kind == HatchKind.ITEM_OUTPUT) && pattern == null && sameLiveIdentity(level) && !resources.resourceTransactionInProgress() && resources.resourceRevision() == liveRevision;
    }

    /**
     * Detached planning may finish against its captured quantities. The fresh
     * startup ticket must prove every selected demand before paying; this view
     * preserves only physical addresses and exact keys, never live capacity.
     */
    private boolean matchesInputPreparation(ServerLevel level) {
        if (!sameLiveIdentity(level) || resources.resourceTransactionInProgress() || resources.inventory().getSlots() != items.size()) {
            return false;
        }
        long liveRevision = resources.resourceRevision();
        for (int slot = 0; slot < items.size(); slot++) {
            var before = items.get(slot);
            var current = resources.inventory().getStackInSlot(slot);
            // Receiving limits do not constrain extraction. Retained read-only tail
            // slots intentionally report their current count as their slot limit.
            if (before.getMaxStackSize() != current.getMaxStackSize() || !ItemStack.isSameItemSameComponents(before, current)) {
                return false;
            }
        }
        if (!sameItemPreparationStamp(level, liveRevision)) {
            return false;
        }
        inputPreparationRevision = liveRevision;
        return true;
    }

    /**
     * Only the quantity of the same incompatible, occupied stack is irrelevant to
     * output capacity.
     */
    private boolean matchesOutputPreparation(ServerLevel level, Set<ItemResourceKey> outputKeys) {
        if (!sameLiveIdentity(level) || resources.resourceTransactionInProgress() || resources.inventory().getSlots() != items.size()) {
            return false;
        }
        for (int slot = 0; slot < items.size(); slot++) {
            if (resources.inventory().getSlotLimit(slot) != limits.get(slot)) {
                return false;
            }
            var before = items.get(slot);
            var current = resources.inventory().getStackInSlot(slot);
            if (before.getMaxStackSize() != current.getMaxStackSize()) {
                return false;
            }
            if (ItemStack.matches(before, current)) {
                continue;
            }
            if (before.isEmpty() || current.isEmpty() || outputKeys.contains(itemKey(slot)) || !ItemStack.isSameItemSameComponents(before, current)) {
                return false;
            }
        }
        return true;
    }

    boolean matches(ServerLevel level) {
        if (pattern != null) {
            return pattern.current();
        }
        if (!sameLiveStamp(level) || resources.resourceTransactionInProgress()) {
            return false;
        }
        if (kind.resource() == ResourceType.ITEM) {
            if (resources.inventory().getSlots() != items.size()) {
                return false;
            }
            for (int slot = 0; slot < items.size(); slot++) {
                if (!itemSlotMatches(slot)) {
                    return false;
                }
            }
        }
        if (kind.resource() == ResourceType.FLUID) {
            if (resources.fluids().count() != tankCount) {
                return false;
            }
            var actual = resources.fluidTank(tankIndex).getFluid();
            if (resources.fluidTank(tankIndex).getCapacity() != capacity || fluid.getAmount() != actual.getAmount() || !FluidStack.isSameFluidSameComponents(fluid, actual)) {
                return false;
            }
        }
        if (kind.resource() == ResourceType.CHEMICAL && (resources.chemicals().count() != tankCount || !chemical.equals(resources.chemicalTank(tankIndex).getStack()) || capacity != resources.chemicalTank(tankIndex).getCapacity())) {
            return false;
        }
        return kind.resource() != ResourceType.ENERGY || energy == resources.energy().stored() && capacity == resources.energy().capacity() && transferLimit == resources.energy().transferLimit();
    }

    boolean itemInputSlotCurrent(ServerLevel level, int slot) {
        return sameLiveStamp(level) && !resources.resourceTransactionInProgress() && resources.inventory().getSlots() == items.size() && (items.isEmpty() || itemSlotMatches(slot));
    }

    private boolean itemSlotMatches(int slot) {
        return resources.inventory().getSlotLimit(slot) == limits.get(slot) && ItemStack.matches(items.get(slot), resources.inventory().getStackInSlot(slot));
    }
}
