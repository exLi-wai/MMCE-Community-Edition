package com.lw.modularmachine.machine.recipe.execution;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Exact tank input reservation over detached per-run views. Full availability
 * and sampled debits use separate capacities and the same owner work allowance.
 * It selects quantities only; fresh typed transactions own binding and payment.
 */
public class TickInputAllocation<K> implements TickOutputWork.Plan {

    public enum Status {
        PENDING,
        READY,
        INSUFFICIENT,
        STALE
    }

    public record Supply<K>(
                            Object address,
                            String part,
                            long revision,
                            int inputGroup,
                            String selector,
                            K resource,
                            long amount) {

        public Supply {
            Objects.requireNonNull(address);
            Objects.requireNonNull(part);
            Objects.requireNonNull(selector);
            if (amount < 0) {
                throw new IllegalArgumentException("Negative captured tank amount");
            }
        }
    }

    public record Demand<K>(int source, String selector, K resource, long fullAmount, long sampledAmount) {

        public Demand {
            Objects.requireNonNull(selector);
            Objects.requireNonNull(resource);
            if (source < 0 || fullAmount <= 0 || sampledAmount < 0 || sampledAmount > fullAmount) {
                throw new IllegalArgumentException("Invalid full or sampled input demand");
            }
        }
    }

    public record Debit(int source, int hatch, long amount) {}

    private record Reserved<K>(long revision, K resource, long captured, long amount) {}

    private final long structureRevision;
    private final long definitionEpoch;
    private List<FrozenRecipeRun> runs;
    private List<List<Supply<K>>> sources;
    private List<Demand<K>> demands;
    private Map<Object, Reserved<K>> fullReserved = new HashMap<>();
    private Map<Object, Reserved<K>> reserved = new HashMap<>();
    private final List<Debit> selected = new ArrayList<>();
    private Status status = Status.PENDING;
    private int row;
    private int hatch;
    private long remaining;
    private boolean initialized;
    private boolean sampled;
    private boolean closed;

    public TickInputAllocation(long structureRevision, long definitionEpoch, List<FrozenRecipeRun> runs, List<List<Supply<K>>> sources, List<Demand<K>> demands) {
        this.structureRevision = structureRevision;
        this.definitionEpoch = definitionEpoch;
        this.runs = List.copyOf(runs);
        this.sources = sources.stream().map(List::copyOf).toList();
        this.demands = List.copyOf(demands);
        if (demands.isEmpty()) {
            status = Status.READY;
        }
    }

    public boolean matches(long structureRevision, long definitionEpoch, List<FrozenRecipeRun> runs, List<List<Supply<K>>> sources, List<Demand<K>> demands) {
        return !closed && this.structureRevision == structureRevision && this.definitionEpoch == definitionEpoch && this.runs.equals(runs) && this.sources.equals(sources) && this.demands.equals(demands);
    }

    /**
     * Rebind a completed startup witness without choosing replacement tanks. Full
     * demand remains mandatory even when its frozen sampled payment is zero. Tick
     * continuations retain their stricter {@link #matches} contract.
     */
    public boolean canBind(long structureRevision, long definitionEpoch, List<FrozenRecipeRun> runs, List<List<Supply<K>>> sources, List<Demand<K>> demands) {
        if (closed || status != Status.READY || this.structureRevision != structureRevision || this.definitionEpoch != definitionEpoch || !this.runs.equals(runs) || !this.demands.equals(demands) || this.sources.size() != sources.size()) {
            return false;
        }
        var current = new HashMap<Object, Supply<K>>();
        for (int source = 0; source < this.sources.size(); source++) {
            var before = this.sources.get(source);
            var fresh = sources.get(source);
            if (before.size() != fresh.size()) {
                return false;
            }
            for (int hatch = 0; hatch < before.size(); hatch++) {
                var captured = before.get(hatch);
                var supply = fresh.get(hatch);
                if (!Objects.equals(captured.address(), supply.address()) || !captured.part().equals(supply.part()) || captured.inputGroup() != supply.inputGroup() || !captured.selector().equals(supply.selector())) {
                    return false;
                }
                var previous = current.putIfAbsent(supply.address(), supply);
                if (previous != null && (previous.revision() != supply.revision() || previous.amount() != supply.amount() || !Objects.equals(previous.resource(), supply.resource()))) {
                    return false;
                }
            }
        }

        return reservationsFit(fullReserved, current) && reservationsFit(reserved, current);
    }

    private boolean reservationsFit(Map<Object, Reserved<K>> reservations, Map<Object, Supply<K>> current) {
        for (var entry : reservations.entrySet()) {
            var supply = current.get(entry.getKey());
            var required = entry.getValue();
            if (supply == null || !Objects.equals(required.resource(), supply.resource()) || supply.amount() < required.amount()) {
                return false;
            }
        }
        return true;
    }

    public Status status() {
        return status;
    }

    public List<Debit> debits() {
        if (closed || status != Status.READY) {
            throw new IllegalStateException("Input witness is not ready");
        }
        return List.copyOf(selected);
    }

    @Override
    public boolean pending() {
        return !closed && status == Status.PENDING;
    }

    @Override
    public int advance(int budget) {
        if (closed || budget < 0) {
            throw new IllegalArgumentException("Closed input plan or negative budget");
        }
        int used = 0;
        while (status == Status.PENDING && used < budget) {
            used++;
            if (row == demands.size()) {
                if (sampled) {
                    status = Status.READY;
                } else {
                    sampled = true;
                    fullReserved = reserved;
                    reserved = new HashMap<>();
                    row = 0;
                }
                continue;
            }
            var demand = demands.get(row);
            if (!initialized) {
                if (demand.source() >= sources.size()) {
                    status = Status.STALE;
                    break;
                }
                remaining = sampled ? demand.sampledAmount() : demand.fullAmount();
                initialized = true;
                hatch = 0;
                if (remaining == 0) {
                    nextRow();
                }
                continue;
            }
            var supplies = sources.get(demand.source());
            if (hatch == supplies.size()) {
                status = sampled ? Status.STALE : Status.INSUFFICIENT;
                break;
            }
            int selectedHatch = hatch++;
            var supply = supplies.get(selectedHatch);
            if (!supply.selector().equals(demand.selector()) || !Objects.equals(supply.resource(), demand.resource())) {
                continue;
            }
            var previous = reserved.get(supply.address());
            if (previous != null && (previous.revision() != supply.revision() || previous.captured() != supply.amount() || !Objects.equals(previous.resource(), supply.resource()))) {
                status = Status.STALE;
                break;
            }
            long already = previous == null ? 0 : previous.amount();
            long take = Math.min(remaining, Math.max(0, supply.amount() - already));
            if (take > 0) {
                reserved.put(
                        supply.address(),
                        new Reserved<>(supply.revision(), supply.resource(), supply.amount(), Math.addExact(already, take)));
                if (sampled) {
                    selected.add(new Debit(demand.source(), selectedHatch, take));
                }
                remaining -= take;
            }
            if (remaining == 0) {
                nextRow();
            }
        }
        return used;
    }

    private void nextRow() {
        row++;
        initialized = false;
    }

    @Override
    public void close() {
        closed = true;
        fullReserved.clear();
        reserved.clear();
        selected.clear();
        sources = List.of();
        demands = List.of();
        runs = List.of();
    }
}
