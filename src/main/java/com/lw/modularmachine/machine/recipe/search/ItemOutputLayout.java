package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeHatchSnapshot;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Detached item-output slot images and their shared capacity domain. Full
 * resource tickets are accepted, but input storage never contributes space.
 * Nothing is inserted during planning.
 */
public final class ItemOutputLayout {

    /** Detached bus image for a paid continuation; no ticket or live hatch. */
    public interface Bus {

        String part();

        String selector();

        boolean bulkItems();

        int itemSlotCount();

        ItemResourceKey itemKey(int slot);

        long itemAmount(int slot);

        List<Integer> slotLimits();
    }

    private record Slot(String part, int index, ItemSlotDomain domain, Object physicalIdentity) {}

    private record SlotAddition(int capturedSlot, int index, ItemResourceKey key, long count) {}

    /** A fresh replacement image; never retained by a pending planner. */
    public record Replacement(RecipeHatchSnapshot hatch, NonNullList<ItemStack> items) {}

    private final Capture capture;

    public ItemOutputLayout(RecipeExecutionTicket ticket, Set<ItemResourceKey> keys) {
        this(new Capture(ticket, keys));
    }

    public ItemOutputLayout(long revision, List<? extends Bus> buses, Set<ItemResourceKey> keys) {
        this(new Capture(revision, buses, keys));
    }

    private ItemOutputLayout(Capture capture) {
        this.capture = capture;
    }

    public static final class Capture {

        private final long revision;
        private List<RecipeHatchSnapshot> hatches;
        private List<? extends Bus> buses;
        private final int hatchCount;
        private final Set<ItemResourceKey> keys;
        private final List<Slot> refs = new ArrayList<>();
        private final List<ResourceSnapshot.OutputSlot<ItemResourceKey>> spaces = new ArrayList<>();
        private final Map<ItemSlotDomain, ResourceSnapshot.SlotLimit<ItemResourceKey>> limitsBySize = new HashMap<>();
        private ResourceSnapshot<ItemResourceKey> snapshot;
        private int hatchIndex, slot;

        public Capture(RecipeExecutionTicket ticket, Set<ItemResourceKey> keys) {
            revision = ticket.structureRevision();
            hatches = ticket.hatches();
            hatchCount = hatches.size();
            this.keys = Set.copyOf(keys);
        }

        private Capture(long revision, List<? extends Bus> buses, Set<ItemResourceKey> keys) {
            this.revision = revision;
            this.buses = buses;
            hatchCount = buses.size();
            this.keys = Set.copyOf(keys);
        }

        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative item output capture budget");
            }
            int used = 0;
            while (hatchIndex < hatchCount && used < budget) {
                used++;
                if (hatches != null) {
                    var hatch = hatches.get(hatchIndex);
                    if (hatch.kind() != HatchKind.ITEM_OUTPUT || slot == hatch.itemSlotCount()) {
                        hatchIndex++;
                        slot = 0;
                        continue;
                    }
                    int i = slot++;
                    add(
                            hatch.partId(),
                            i,
                            hatch.selector(),
                            hatch.bulkItems(),
                            hatch.slotLimits().get(i),
                            hatch.itemKey(i),
                            hatch.itemAmount(i),
                            hatch.detachedPhysicalIdentity());
                } else {
                    var bus = buses.get(hatchIndex);
                    if (slot == bus.itemSlotCount()) {
                        hatchIndex++;
                        slot = 0;
                        continue;
                    }
                    int i = slot++;
                    add(
                            bus.part(),
                            i,
                            bus.selector(),
                            bus.bulkItems(),
                            bus.slotLimits().get(i),
                            bus.itemKey(i),
                            bus.itemAmount(i),
                            null);
                }
            }
            if (complete() && snapshot == null) {
                snapshot = ResourceSnapshot.takeOwnership(revision, Map.of(), spaces);
                hatches = null;
                buses = null;
            }
            return used;
        }

        private void add(String part, int index, String selector, boolean bulk, int limit, ItemResourceKey key, long amount, Object physicalIdentity) {
            var domain = new ItemSlotDomain(limit, selector, bulk);
            var limits = limitsBySize.computeIfAbsent(domain, current -> current.outputLimits(keys));
            refs.add(new Slot(part, index, domain, physicalIdentity));
            spaces.add(new ResourceSnapshot.OutputSlot<>(key, amount, limit, limits));
        }

        public boolean complete() {
            return hatchIndex == hatchCount;
        }

        public ItemOutputLayout layout() {
            if (!complete()) {
                throw new IllegalStateException("Incomplete item output capture");
            }
            advance(0);
            return new ItemOutputLayout(this);
        }
    }

    public ResourceSnapshot<ItemResourceKey> snapshot() {
        if (!capture.complete()) {
            throw new IllegalStateException("Incomplete item output capture");
        }
        capture.advance(0);
        return capture.snapshot;
    }

    public Planning plan(RecipeCandidate<ItemResourceKey> candidate) {
        return new Planning(() -> RecipePlanner.prepareOutputs(snapshot(), candidate), candidate.outputs().isEmpty());
    }

    public Planning planPaidOutputs(RecipePlanner.PaidOutputs<ItemResourceKey> outputs) {
        return new Planning(() -> outputs.prepare(snapshot()), false);
    }

    public final class Planning extends OutputPlanningSession<ItemResourceKey> {

        private Supplier<RecipePlanner.Session<ItemResourceKey>> preparation;
        private Map<String, List<SlotAddition>> pendingAdditions;
        private Map<String, List<SlotAddition>> additions;
        private Set<Integer> claimedSlots;
        private Iterator<Map.Entry<String, List<SlotAddition>>> additionGroups;

        private Planning(Supplier<RecipePlanner.Session<ItemResourceKey>> preparation, boolean empty) {
            super(empty);
            this.preparation = empty ? null : preparation;
            additions = empty ? Map.of() : null;
        }

        @Override
        int captureInputs(int budget) {
            return capture.advance(budget);
        }

        @Override
        boolean captureComplete() {
            return capture.complete();
        }

        @Override
        RecipePlanner.Session<ItemResourceKey> openSession() {
            pendingAdditions = new LinkedHashMap<>();
            claimedSlots = new HashSet<>();
            var result = preparation.get();
            preparation = null;
            return result;
        }

        @Override
        void add(RecipePlan.Insertion<ItemResourceKey> insertion) {
            if (!claimedSlots.add(insertion.slot())) {
                throw new IllegalArgumentException("Output slot claimed twice");
            }
            var slot = capture.refs.get(insertion.slot());
            pendingAdditions.computeIfAbsent(slot.part(), ignored -> new ArrayList<>())
                    .add(new SlotAddition(insertion.slot(), slot.index(), insertion.key(), insertion.count()));
        }

        @Override
        boolean freezeStep() {
            if (additionGroups == null) {
                additionGroups = pendingAdditions.entrySet().iterator();
            }
            if (additionGroups.hasNext()) {
                var group = additionGroups.next();
                group.setValue(Collections.unmodifiableList(group.getValue()));
                return false;
            }
            claimedSlots = null;
            additionGroups = null;
            additions = Collections.unmodifiableMap(pendingAdditions);
            pendingAdditions = null;

            return true;
        }

        public Set<String> targetParts() {
            if (additions == null) {
                throw new IllegalStateException("Item output metadata has not been planned");
            }
            return additions.keySet();
        }

        /** Check only the planned slots, without copying the bus or staging any writes. */
        public boolean fits(RecipeHatchSnapshot hatch) {
            for (var addition : additions.getOrDefault(hatch.partId(), List.of())) {
                if (!fits(hatch, addition)) {
                    return false;
                }
            }
            return true;
        }

        private boolean fits(RecipeHatchSnapshot hatch, SlotAddition addition) {
            var slot = capture.refs.get(addition.capturedSlot());
            int index = addition.index();
            if (index >= hatch.itemSlotCount() || slot.domain().bulk() != hatch.bulkItems() || !slot.domain().selector().equals(hatch.selector()) || !addition.key().selector().equals(hatch.selector()) || slot.physicalIdentity() != null && !slot.physicalIdentity().equals(hatch.detachedPhysicalIdentity())) {
                return false;
            }
            var domain = new ItemSlotDomain(hatch.slotLimits().get(index), hatch.selector(), hatch.bulkItems());
            long before = hatch.itemAmount(index);
            return addition.count() > 0 && addition.count() <= domain.capacityFor(addition.key()) - before && (before == 0 || hatch.matchingItemKey(index, addition.key()) != null);
        }

        public Map<String, Replacement> prepare(RecipeExecutionTicket fresh) {
            fresh.requireServerThread();
            if (additions == null) {
                throw new IllegalStateException("Item output metadata has not been planned");
            }
            if (selected() == null) {
                return Map.of();
            }
            var snapshot = snapshot();
            if (selected().sourceRevision() != snapshot.revision() || fresh.structureRevision() != snapshot.revision()) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
            var hatches = new HashMap<String, RecipeHatchSnapshot>();
            for (var hatch : fresh.hatches()) {
                if (hatch.kind() == HatchKind.ITEM_OUTPUT && hatches.putIfAbsent(hatch.partId(), hatch) != null) {
                    throw new UpgradeRecipeCheckHandlers.StaleException();
                }
            }
            var changed = new LinkedHashMap<String, Replacement>();
            for (var group : additions.entrySet()) {
                var hatch = hatches.get(group.getKey());
                if (hatch == null || !fits(hatch)) {
                    throw new UpgradeRecipeCheckHandlers.StaleException();
                }
                var contents = hatch.copyItemContents();
                for (var addition : group.getValue()) {
                    var before = contents.get(addition.index());
                    int total = Math.toIntExact(before.getCount() + addition.count());
                    // Keep all unrelated fresh slots and add to this target's current
                    // stack. The old captured quantity is never a replacement baseline.
                    if (before.isEmpty()) {
                        contents.set(addition.index(), addition.key().stack(1).copyWithCount(total));
                    } else {
                        contents.set(addition.index(), before.copyWithCount(total));
                    }
                }
                changed.put(group.getKey(), new Replacement(hatch, contents));
            }
            return Map.copyOf(changed);
        }
    }
}
