package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeHatchSnapshot;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemInputAllocation;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.ItemSlotRef;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.fluid.FluidRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemMatcherBinding;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.HolderLookup;
import net.neoforged.neoforge.fluids.FluidStack;

import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import it.unimi.dsi.fastutil.objects.Object2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Internal server-owned views for one captured search and its input groups.
 * Only the detached input image may supply matches to a later capture.
 */
public final class RecipeSearchResources {

    private record PhysicalView(Object storage, int slot, String selector) {

        @Override
        public boolean equals(Object other) {
            return other instanceof PhysicalView value && Objects.equals(storage, value.storage) && slot == value.slot && selector.equals(value.selector);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * Objects.hashCode(storage) + slot) + selector.hashCode();
        }
    }

    private final RecipeCatalog catalog;
    final RecipeSearch.LockedRestart restart;
    final StartupItemIndex startupItems;
    private final Set<ItemResourceKey> targetInputKeys;
    private Map<RecipeHatchSnapshot, StoredFluid> fluids;
    private Map<RecipeHatchSnapshot, ChemicalResourceKey> chemicals;
    private final Map<RecipeExecutionTicket, Map<RecipeSearchBinding.EnergyPort, Boolean>> energyHatches = new Reference2ObjectOpenHashMap<>();
    private final Map<ItemSlotDomain, ResourceSnapshot.SlotLimit<ItemResourceKey>> limits = new Object2ObjectOpenHashMap<>();
    private final List<ItemSlotRef> outputRefs = new ArrayList<>();
    private final List<ResourceSnapshot.OutputSlot<ItemResourceKey>> buildingOutputs = new ArrayList<>();
    private List<ResourceSnapshot.OutputSlot<ItemResourceKey>> outputSpaces;

    RecipeSearchResources(RecipeCatalog catalog) {
        this(catalog, null, null);
    }

    RecipeSearchResources(RecipeCatalog catalog, RecipeCatalog.CandidateFilter filter, RecipeSearch.LockedRestart restart) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.restart = restart;
        var target = filter != null && filter.allowedIds != null && filter.allowedIds.size() == 1 ? catalog
                .searchEntry(filter.allowedIds.iterator().next()) : null;
        startupItems = restart == null && target == null ? catalog.startupItems() : null;
        targetInputKeys = target == null || target.transformsInputs() ? null : target.inputs().input.keySet();
    }

    /**
     * Detached, group-local matcher results. No ticket, lease or live BE is
     * retained.
     */
    static final long RETENTION_BYTES = 4L * 1024 * 1024;
    static final long ENTRY_BYTES = 64L;

    static final class InputImage {

        private record Slot(long revision, ItemResourceKey key, long amount, List<ItemResourceKey> conditions) {}

        private final Map<PhysicalView, Slot> slots = new Object2ObjectOpenHashMap<>();
        private int entries;

        int size() {
            return entries;
        }
    }

    /**
     * Each group owns its counts, including the shared hatches visible in that group.
     */
    final class GroupItems {

        private final RecipeExecutionTicket ticket;
        RecipeItemInputAllocation.MatchingSlots matchingSlots;
        private Map<ItemResourceKey, Long> reusableCounts;
        private boolean validating;
        private boolean reusedCounts;
        private Object2LongMap<ItemResourceKey> counts = new Object2LongOpenHashMap<>();
        private int hatchIndex;
        private int slotIndex;
        private final Set<PhysicalView> seen = new ObjectOpenHashSet<>();
        private final InputImage previous;
        private InputImage image;
        private Set<ItemResourceKey> changedKeys;
        private int revisited;
        private Object address;
        private PhysicalView matchingSlot;
        private List<ItemResourceKey> conditions;
        private Iterator<ItemResourceKey> reusedConditions;
        private boolean slotChanged;
        private Iterator<ItemMatcherBinding> matcherKeys;
        private ItemResourceKey matchingKey;
        private long matchingCount;
        private boolean snapshotTaken;
        private final Object2BooleanMap<RecipeSearchBinding.EnergyPort> energyHatchKeys = new Object2BooleanOpenHashMap<>();

        GroupItems(RecipeExecutionTicket ticket) {
            this(ticket, null, null);
        }

        GroupItems(RecipeExecutionTicket ticket, InputImage previous, Map<ItemResourceKey, Long> reusableCounts) {
            this.ticket = ticket;
            image = startupItems != null ? new InputImage() : null;
            this.previous = image == null ? null : previous;
            this.reusableCounts = reusableCounts;
            validating = this.previous != null && reusableCounts != null;
            changedKeys = this.previous == null ? null : new ObjectOpenHashSet<>();
            matchingSlots = (startupItems != null || restart != null || targetInputKeys != null) ? new RecipeItemInputAllocation.MatchingSlots() : null;
        }

        // Even unchanged notifications are only hints. Check the actual occupied
        // slots, exact components and long counts before sharing the old map. This
        // also maps a reordered delivery to this ticket's current virtual indices.
        private void validateSlot(RecipeHatchSnapshot hatch) {
            if (slotIndex == 0) {
                address = hatch.patternInput() ? null : hatch.detachedPhysicalIdentity();
                matchingSlots.include(hatch);
            }
            int slot = hatch.nextInputSlot(slotIndex);
            if (slot < 0) {
                hatchIndex++;
                slotIndex = 0;
                return;
            }
            slotIndex = slot + 1;
            var view = physicalView(hatch, slot);
            if (!seen.add(view)) {
                return;
            }
            var old = previous.slots.get(view);
            if (old == null || hatch.revision() < old.revision() || old.amount() != hatch.itemAmount(slot) || hatch.matchingItemKey(slot, old.key()) == null) {
                restartCapture();
                return;
            }
            matchingSlots.add(hatch, slot, old.key());
        }

        private PhysicalView physicalView(RecipeHatchSnapshot hatch, int slot) {
            var key = hatch.patternInput() ? hatch.detachedItemStorage(slot) : address;
            int index = hatch.patternInput() && !hatch.independentPatternStorage() ? 0 : slot;
            return new PhysicalView(key, index, hatch.selector());
        }

        private void restartCapture() {
            validating = false;
            reusableCounts = null;
            hatchIndex = 0;
            slotIndex = 0;
            seen.clear();
            matchingSlots = new RecipeItemInputAllocation.MatchingSlots();
        }

        int advance(int budget) {
            if (snapshotTaken) {
                return 0;
            }
            int used = 0;
            while (validating && used < budget) {
                used++;
                if (hatchIndex == ticket.hatches().size()) {
                    if (seen.size() != previous.slots.size()) {
                        restartCapture();
                    } else {
                        validating = false;
                        reusedCounts = true;
                        image = previous;
                        revisited = seen.size();
                        hatchIndex = 0;
                    }
                } else {
                    var hatch = ticket.hatches().get(hatchIndex);
                    if (hatch.kind() == HatchKind.ITEM_INPUT) {
                        validateSlot(hatch);
                    } else {
                        hatchIndex++;
                    }
                }
            }
            while (hatchIndex < ticket.hatches().size() && used < budget) {
                var hatch = ticket.hatches().get(hatchIndex);
                used++;
                if (reusedConditions != null) {
                    if (reusedConditions.hasNext()) {
                        addCount(reusedConditions.next(), matchingCount);
                    } else {
                        reusedConditions = null;
                    }
                    continue;
                }
                if (matcherKeys != null) {
                    if (matcherKeys.hasNext()) {
                        var matcher = matcherKeys.next();
                        if (matcher.matches(matchingKey)) {
                            captureCondition(matcher.condition());
                        }
                    } else {
                        matcherKeys = null;
                        remember(hatch, null);
                    }
                    continue;
                }
                if (hatch.kind() == HatchKind.ITEM_INPUT && restart != null && !restart.requiresConditionProof()) {
                    if ((restart.itemKeys() == null || !restart.itemKeys().isEmpty()) && (restart.singleInput == null || restart.singleInput.selector().equals(hatch.selector())) && slotIndex < hatch.itemSlotCount()) {
                        captureLockedSlot(hatch, slotIndex++);
                        continue;
                    }
                } else if (hatch.kind() == HatchKind.ITEM_INPUT && !reusedCounts) {
                    if (slotIndex == 0) {
                        address = hatch.patternInput() ? null : hatch.detachedPhysicalIdentity();
                        if (matchingSlots != null) {
                            matchingSlots.include(hatch);
                        }
                    }
                    int slot = hatch.nextInputSlot(slotIndex);
                    if (slot >= 0) {
                        slotIndex = slot + 1;
                        var view = physicalView(hatch, slot);
                        var old = previous == null ? null : previous.slots.get(view);
                        // The revision belongs to this exact hatch. Validate the actual key
                        // as well, so a missed notification cannot resurrect an old member.
                        var same = old == null || hatch.revision() < old.revision() ? null : hatch.matchingItemKey(slot, old.key());
                        var key = same == null ? hatch.itemKey(slot) : same;
                        if (key != null && seen.add(view)) {
                            long count = hatch.itemAmount(slot);
                            matchingCount = count;
                            matchingKey = key;
                            matchingSlot = view;
                            if (same != null) {
                                revisited++;
                                slotChanged = count != old.amount();
                                matchingSlots.add(hatch, slot, key);
                                addCount(key, count);
                                conditions = old.conditions();
                                reusedConditions = conditions.iterator();
                                remember(hatch, old);
                                continue;
                            }
                            slotChanged = true;
                            conditions = image == null ? null : new ArrayList<>();
                            var alias = inputAlias(key);
                            if (matchingSlots != null && (targetInputKeys == null || targetInputKeys.contains(key) || alias != null && targetInputKeys.contains(alias))) {
                                matchingSlots.add(hatch, slot, key);
                            }
                            addCount(key, count);
                            if (alias != null) {
                                captureCondition(alias);
                            }
                            var exact = catalog.exactItemInputMatcher(key);
                            if (exact != null) {
                                captureCondition(exact.condition());
                            }
                            matcherKeys = catalog.itemInputMatchers(key.item()).iterator();
                        }
                        continue;
                    }
                } else if (hatch.kind() == HatchKind.ITEM_OUTPUT && outputSpaces == null && slotIndex < hatch.itemSlotCount()) {
                    int slot = slotIndex++;
                    int capacity = hatch.slotLimits().get(slot);
                    var domain = new ItemSlotDomain(capacity, hatch.selector(), hatch.bulkItems());
                    var accepted = limits
                            .computeIfAbsent(domain, current -> current.outputLimits(catalog.recipes().outputKeys()));
                    var output = new ResourceSnapshot.OutputSlot<>(hatch.itemKey(slot), hatch.itemAmount(slot), capacity, accepted);
                    outputRefs.add(new ItemSlotRef(hatch.partId(), slot));
                    buildingOutputs.add(output);
                    continue;
                }
                if (hatch.kind() == HatchKind.ENERGY_INPUT) {
                    energyHatchKeys.put(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, hatch.selector()), true);
                } else if (hatch.kind() == HatchKind.ENERGY_OUTPUT) {
                    energyHatchKeys.put(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, hatch.selector()), true);
                }
                hatchIndex++;
                slotIndex = 0;
            }
            if (complete() && outputSpaces == null) {
                // Every group has the same physical output hatches, in the same order.
                outputSpaces = List.copyOf(buildingOutputs);
                buildingOutputs.clear();
            }
            if (complete()) {
                // All hatch visits are already charged above; this private map never changes
                // after completion.
                energyHatches.putIfAbsent(ticket, Collections.unmodifiableMap(energyHatchKeys));
            }
            return used;
        }

        boolean complete() {
            return !validating && hatchIndex == ticket.hatches().size();
        }

        private void addCount(ItemResourceKey key, long amount) {
            counts.mergeLong(key, amount, Math::addExact);
            if (slotChanged && changedKeys != null) {
                changedKeys.add(key);
            }
        }

        private void captureCondition(ItemResourceKey key) {
            addCount(key, matchingCount);
            if (image != null) {
                if (!canRetain(conditions.size() + 1L)) {
                    return;
                }
                conditions.add(key);
            }
        }

        // Dropping the optional replay image never drops a live count or a physical
        // slot.
        private boolean canRetain(long conditionCount) {
            if ((image.entries + 1L + conditionCount) * ENTRY_BYTES > RETENTION_BYTES) {
                image = null;
                conditions = null;
                return false;
            }
            return true;
        }

        private void remember(RecipeHatchSnapshot hatch, InputImage.Slot old) {
            if (image == null || !canRetain(conditions.size())) {
                return;
            }
            image.entries = Math.addExact(image.entries, Math.incrementExact(conditions.size()));
            image.slots.put(
                    matchingSlot,
                    old != null && old.revision() == hatch.revision() && !slotChanged ? old : new InputImage.Slot(
                            hatch.revision(),
                            matchingKey,
                            matchingCount,
                            List.copyOf(conditions)));
        }

        boolean reusedCounts() {
            return reusedCounts;
        }

        InputImage inputImage() {
            return image;
        }

        // Only quantities and additions need a sparse diff. A removed/replaced
        // physical slot can also remove aliases, so compare both complete maps.
        Set<ItemResourceKey> changedKeys() {
            return previous != null && revisited == previous.slots.size() ? changedKeys : null;
        }

        RecipeItemInputAllocation.MatchingSlots completeMatchingSlots() {
            // A locked or single-ID capture may contain only the original keys.
            // Alternative declarations must be able to introduce other inputs.
            return targetInputKeys == null && restart == null ? matchingSlots : null;
        }

        private void captureLockedSlot(RecipeHatchSnapshot hatch, int slot) {
            if (restart.singleInput != null) {
                var key = hatch.matchingItemKey(slot, restart.singleInput);
                if (key != null) {
                    long amount = hatch.itemAmount(slot);
                    counts.mergeLong(restart.singleInput, amount, Math::addExact);
                    matchingSlots.add(hatch, slot, key);
                }
                return;
            }
            var key = hatch.itemKey(slot);
            if (key == null) {
                return;
            }
            var declared = restart.itemKeys();
            var alias = inputAlias(key);
            if (declared != null && alias != null && !declared.contains(alias)) {
                alias = null;
            }
            boolean exact = declared == null || declared.contains(key);
            if (!exact && alias == null) {
                return;
            }
            matchingSlots.add(hatch, slot, key);
            long amount = hatch.itemAmount(slot);
            if (exact) {
                counts.mergeLong(key, amount, Math::addExact);
            }
            if (alias != null) {
                counts.mergeLong(alias, amount, Math::addExact);
            }
        }

        private ItemResourceKey inputAlias(ItemResourceKey key) {
            if (catalog.itemInputAliases().isEmpty() && !catalog.hasDynamicInputRecipes()) {
                return null;
            }
            var alias = key.ignoringComponents();
            return catalog.hasDynamicInputRecipes() || catalog.itemInputAliases().contains(alias) ? alias : null;
        }

        ResourceSnapshot<ItemResourceKey> snapshot() {
            if (snapshotTaken) {
                throw new IllegalStateException("Item resource snapshot was already transferred");
            }
            snapshotTaken = true;
            if (reusedCounts) {
                return new ResourceSnapshot<>(ticket.structureRevision(), reusableCounts, outputSpaces);
            }
            var ownedCounts = counts;
            counts = Object2LongMaps.emptyMap();
            // Output capacity is a completed immutable view shared by every input
            // group in this search. Only the group-local input map transfers here.
            return ResourceSnapshot.takeOwnership(ticket.structureRevision(), ownedCounts, outputSpaces);
        }
    }

    void release(RecipeExecutionTicket ticket) {
        energyHatches.remove(ticket);
    }

    ItemSlotRef outputRef(int index) {
        return outputRefs.get(index);
    }

    /** Internal cross-package access for recipe orchestration. */
    public Fluids fluids(RecipeExecutionTicket ticket) {
        ticket.requireServerThread();
        if (fluids == null) {
            fluids = new Reference2ObjectOpenHashMap<>();
        }
        var inputs = new Object2ObjectOpenHashMap<FluidRecipeIndex.Key, List<StoredFluid>>();
        var inputAmounts = new Object2ObjectOpenHashMap<FluidResourceKey, BigInteger>();
        var physicalInputs = new Object2ObjectOpenHashMap<Object, StoredFluid>();
        for (var hatch : ticket.hatches()) {
            if (hatch.kind() != HatchKind.FLUID_INPUT) {
                continue;
            }
            var stored = fluids.computeIfAbsent(hatch, current -> new StoredFluid(current, ticket.level().registryAccess()));
            var previous = physicalInputs.putIfAbsent(stored.address, stored);
            if (previous != null) {
                if (!previous.sameInputImage(stored)) {
                    throw new UpgradeRecipeCheckHandlers.StaleException();
                }
                continue;
            }
            if (!stored.stack.isEmpty()) {
                var key = new FluidRecipeIndex.Key(stored.stack.getFluid(), hatch.selector());
                inputs.computeIfAbsent(key, ignored -> new ArrayList<>()).add(stored);
                inputAmounts.merge(stored.key, BigInteger.valueOf(stored.amount), BigInteger::add);
            }
        }

        return new Fluids(inputs, inputAmounts, ticket.level().registryAccess());
    }

    /**
     * Available only after the shared, budgeted hatch capture finishes for this
     * exact input group. Internal cross-package access for recipe orchestration.
     */
    public boolean energyHatchesCaptured(RecipeExecutionTicket ticket) {
        ticket.requireServerThread();
        return energyHatches.containsKey(ticket);
    }

    /** Internal cross-package access for recipe orchestration. */
    public Map<RecipeSearchBinding.EnergyPort, Boolean> energyHatches(RecipeExecutionTicket ticket) {
        ticket.requireServerThread();
        var hatches = energyHatches.get(ticket);
        if (hatches == null) {
            throw new IllegalStateException("Energy port capture is still pending");
        }
        return hatches;
    }

    /** Internal cross-package access for recipe orchestration. */
    public Set<ChemicalResourceKey> chemicalInputKeys(RecipeExecutionTicket ticket) {
        ticket.requireServerThread();
        if (chemicals == null) {
            chemicals = new Reference2ObjectOpenHashMap<>();
        }
        var keys = new ObjectOpenHashSet<ChemicalResourceKey>();
        for (var hatch : ticket.hatches()) {
            if (hatch.kind() == HatchKind.CHEMICAL_INPUT && !hatch.chemical().isEmpty()) {
                keys.add(
                        chemicals.computeIfAbsent(
                                hatch,
                                current -> new ChemicalResourceKey(current.chemical().chemical(), current.selector())));
            }
        }

        return Set.copyOf(keys);
    }

    private static final class StoredFluid {

        private final Object address;
        private final long revision;
        private final String selector;
        private final FluidStack stack;
        private final FluidResourceKey key;
        private final long amount;

        private StoredFluid(RecipeHatchSnapshot hatch, HolderLookup.Provider registries) {
            address = hatch.physicalIdentity();
            revision = hatch.revision();
            selector = hatch.selector();
            stack = hatch.fluid();
            amount = hatch.fluidAmount();
            if (amount < 0 || (amount == 0) != stack.isEmpty()) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
            key = stack.isEmpty() ? null : new FluidResourceKey(stack, registries).withSelector(selector);
        }

        private boolean sameInputImage(StoredFluid other) {
            return revision == other.revision && amount == other.amount && selector.equals(other.selector) && Objects.equals(key, other.key);
        }
    }

    /**
     * Internal captured fluid availability shared with built-in search strategies.
     */
    public static final class Fluids {

        private final Map<FluidRecipeIndex.Key, List<StoredFluid>> inputs;
        private final Map<FluidResourceKey, BigInteger> inputAmounts;
        private final HolderLookup.Provider registries;

        private Fluids(Map<FluidRecipeIndex.Key, List<StoredFluid>> inputs, Map<FluidResourceKey, BigInteger> inputAmounts, HolderLookup.Provider registries) {
            this.inputs = freeze(inputs);
            this.inputAmounts = Map.copyOf(inputAmounts);
            this.registries = registries;
        }

        public RequiredInputQuery<FluidRecipeIndex.Key> inputQuery(FluidRecipeIndex index) {
            return RequiredInputQuery.fromImmutableSnapshot(index.inputs(), inputs);
        }

        public boolean inputsAvailable(List<FluidRequirement> required, String defaultSelector) {
            if (required.isEmpty()) {
                return true;
            }
            var reserved = new Object2ObjectOpenHashMap<FluidResourceKey, BigInteger>();
            for (var row : required) {
                var demand = row.stack();
                var key = new FluidResourceKey(demand, registries).withSelector(row.selector(defaultSelector));
                var amount = reserved.merge(key, BigInteger.valueOf(demand.getAmount()), BigInteger::add);
                if (amount.compareTo(inputAmounts.getOrDefault(key, BigInteger.ZERO)) > 0) {
                    return false;
                }
            }

            return true;
        }

        private static <K> Map<K, List<StoredFluid>> freeze(Map<K, List<StoredFluid>> source) {
            var result = new Object2ObjectOpenHashMap<K, List<StoredFluid>>();
            source.forEach((key, value) -> result.put(key, List.copyOf(value)));

            return Map.copyOf(result);
        }
    }
}
