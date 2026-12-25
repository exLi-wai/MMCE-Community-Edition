package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemSlotDomain;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Captured, coarse output bound for one unpaid plan. Occupied exact keys and
 * empty-slot capacity domains are captured once under the owner's work budget.
 * Each key may count the same empty slots; the exact layout owns joint placement.
 */
final class RecipeItemOutputLimit {

    private enum Phase {
        ROWS,
        CAPTURE,
        NEXT_KEY,
        EMPTY_DOMAINS,
        LIMIT,
        DONE
    }

    private static final class Demand {

        private BigInteger required = BigInteger.ZERO;
        private BigInteger fixed = BigInteger.ZERO;
    }

    private final RecipeExecutionTicket source;
    private final List<RecipeCandidate.Output<ItemResourceKey>> outputs;
    private final boolean aggregate;
    private final Map<ItemResourceKey, Demand> demands = new LinkedHashMap<>();
    private final Map<ItemResourceKey, BigInteger> occupiedCapacity = new HashMap<>();
    private final Map<String, Map<ItemSlotDomain, BigInteger>> emptyDomains = new HashMap<>();
    private Phase phase = Phase.ROWS;
    private int rowIndex;
    private Iterator<Map.Entry<ItemResourceKey, Demand>> entries;
    private Map.Entry<ItemResourceKey, Demand> current;
    private Iterator<Map.Entry<ItemSlotDomain, BigInteger>> domains;
    private int hatchIndex;
    private int slotIndex;
    private BigInteger capacity;
    private int maximum = Integer.MAX_VALUE;

    RecipeItemOutputLimit(RecipeExecutionTicket source, RecipeCandidate<ItemResourceKey> candidate, boolean aggregate) {
        this.source = Objects.requireNonNull(source, "source");
        outputs = Objects.requireNonNull(candidate, "candidate").outputs();
        this.aggregate = aggregate;
    }

    int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative item output limit budget");
        }
        source.requireServerThread();
        int used = 0;
        while (!complete() && used < budget) {
            used++;
            switch (phase) {
                case ROWS -> collectRow();
                case CAPTURE -> captureSlot();
                case NEXT_KEY -> nextKey();
                case EMPTY_DOMAINS -> collectEmptyCapacity();
                case LIMIT -> calculateLimit();
                case DONE -> throw new IllegalStateException("Completed item output limit advanced");
            }
        }
        return used;
    }

    boolean complete() {
        return phase == Phase.DONE;
    }

    int maximum() {
        if (!complete()) {
            throw new IllegalStateException("Incomplete item output limit");
        }
        return maximum;
    }

    private void collectRow() {
        if (rowIndex == outputs.size()) {
            if (demands.isEmpty()) {
                phase = Phase.DONE;
            } else {
                phase = Phase.CAPTURE;
            }
            return;
        }
        var output = outputs.get(rowIndex++);
        if (output.ignoreOutputCheck()) {
            return;
        }
        var demand = demands.computeIfAbsent(output.key(), ignored -> new Demand());
        var amount = BigInteger.valueOf(output.count());
        if (aggregate && output.parallelUnaffected()) {
            demand.fixed = demand.fixed.add(amount);
        } else {
            demand.required = demand.required.add(amount);
        }
    }

    private void nextKey() {
        if (!entries.hasNext()) {
            phase = Phase.DONE;
            return;
        }
        current = entries.next();
        capacity = occupiedCapacity.getOrDefault(current.getKey(), BigInteger.ZERO);
        domains = emptyDomains.getOrDefault(current.getKey().selector(), Map.of()).entrySet().iterator();
        phase = Phase.EMPTY_DOMAINS;
    }

    private void captureSlot() {
        if (hatchIndex == source.hatches().size()) {
            entries = demands.entrySet().iterator();
            phase = Phase.NEXT_KEY;
            return;
        }
        var hatch = source.hatches().get(hatchIndex);
        if (hatch.kind() != HatchKind.ITEM_OUTPUT || slotIndex == hatch.itemSlotCount()) {
            hatchIndex++;
            slotIndex = 0;
            return;
        }
        int slot = slotIndex++;
        long amount = hatch.itemAmount(slot);
        var domain = new ItemSlotDomain(hatch.slotLimits().get(slot), hatch.selector(), hatch.bulkItems());
        if (amount == 0) {
            emptyDomains.computeIfAbsent(hatch.selector(), ignored -> new HashMap<>())
                    .merge(domain, BigInteger.ONE, BigInteger::add);
            return;
        }
        var key = hatch.itemKey(slot);
        if (demands.containsKey(key)) {
            long available = Math.max(0L, (long) domain.capacityFor(key) - amount);
            occupiedCapacity.merge(key, BigInteger.valueOf(available), BigInteger::add);
        }
    }

    private void collectEmptyCapacity() {
        if (!domains.hasNext()) {
            phase = Phase.LIMIT;
            return;
        }
        var domain = domains.next();
        capacity = capacity.add(domain.getValue().multiply(BigInteger.valueOf(domain.getKey().capacityFor(current.getKey()))));
    }

    private void calculateLimit() {
        var demand = current.getValue();
        if (capacity.compareTo(demand.fixed) < 0) {
            maximum = 0;
            phase = Phase.DONE;
            return;
        }
        if (demand.required.signum() > 0) {
            var available = capacity.subtract(demand.fixed).divide(demand.required);
            if (available.compareTo(BigInteger.valueOf(maximum)) < 0) {
                maximum = available.intValueExact();
            }
        }
        phase = maximum == 0 ? Phase.DONE : Phase.NEXT_KEY;
    }
}
