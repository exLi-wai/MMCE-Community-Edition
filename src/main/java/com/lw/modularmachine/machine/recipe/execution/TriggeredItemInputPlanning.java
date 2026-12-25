package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.allocation.ItemCapacityAllocation;
import com.lw.modularmachine.machine.recipe.execution.TickInputAllocation.Status;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Detached trigger input proof and sampled witness using the common item
 * solver.
 */
final class TriggeredItemInputPlanning implements TickOutputWork.Plan {

    record Supply(
                  Object address,
                  String part,
                  long revision,
                  int inputGroup,
                  String selector,
                  int hatch,
                  int slot,
                  ItemResourceKey key,
                  long amount) {

        Supply {
            Objects.requireNonNull(address, "address");
            Objects.requireNonNull(part, "part");
            Objects.requireNonNull(selector, "selector");
            if (hatch < 0 || slot < 0 || amount < 0) {
                throw new IllegalArgumentException("Invalid captured trigger input supply");
            }
        }
    }

    record Demand(int source, ItemResourceKey key, long fullAmount, long sampledAmount) {

        Demand {
            Objects.requireNonNull(key, "key");
            if (source < 0 || fullAmount <= 0 || sampledAmount < 0 || sampledAmount > fullAmount) {
                throw new IllegalArgumentException("Invalid trigger input demand");
            }
        }
    }

    record Debit(int source, int hatch, int slot, long amount) {}

    private record Slot(Object address, int slot) {}

    private record View(int source, String selector) {}

    private static final class Physical {

        final Supply captured;
        final ItemResourceKey key;
        final Map<View, Supply> views = new HashMap<>();

        Physical(Supply captured) {
            this.captured = captured;
            key = captured.key() == null ? null : captured.key().withSelector("");
        }

        boolean sameImage(Supply other) {
            return captured.revision() == other.revision() && captured.amount() == other.amount() && Objects.equals(key, other.key() == null ? null : other.key().withSelector(""));
        }
    }

    private enum Stage {
        CAPTURE,
        CAPACITIES,
        DEMANDS,
        SOLVE,
        COLLECT,
        FINISHED
    }

    private List<List<Supply>> sources;
    private List<Demand> demands;
    private Map<Slot, Physical> byAddress = new LinkedHashMap<>();
    private List<Physical> physical = new ArrayList<>();
    private List<Debit> selected = new ArrayList<>();
    private ItemCapacityAllocation solver;
    private long[] capacities;
    private long[] quantities;
    private int source;
    private int supply;
    private int row;
    private boolean sampled;
    private boolean closed;
    private Status status = Status.PENDING;
    private Stage stage = Stage.CAPTURE;

    TriggeredItemInputPlanning(List<List<Supply>> sources, List<Demand> demands) {
        this.sources = sources.stream().map(List::copyOf).toList();
        this.demands = List.copyOf(demands);
        if (demands.isEmpty()) {
            finish(Status.READY);
        }
    }

    Status status() {
        return status;
    }

    List<Debit> debits() {
        if (closed || status != Status.READY) {
            throw new IllegalStateException("Trigger input witness is not ready");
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
            throw new IllegalArgumentException("Closed trigger input plan or negative budget");
        }
        int used = 0;
        try {
            while (pending() && used < budget) {
                if (stage == Stage.SOLVE) {
                    used += solver.advance(budget - used);
                    if (!solver.complete()) {
                        break;
                    }
                    if (!solver.feasible()) {
                        finish(sampled ? Status.STALE : Status.INSUFFICIENT);
                    } else if (!sampled) {
                        solver.close();
                        solver = null;
                        sampled = true;
                        beginSolver();
                    } else {
                        row = supply = 0;
                        stage = Stage.COLLECT;
                    }
                    continue;
                }
                used++;
                switch (stage) {
                    case CAPTURE -> captureSupply();
                    case CAPACITIES -> buildCapacity();
                    case DEMANDS -> buildDemand();
                    case COLLECT -> collectDebit();
                    case SOLVE, FINISHED -> throw new IllegalStateException("Unexpected trigger input planning stage");
                }
            }
            return used;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void captureSupply() {
        if (source == sources.size()) {
            byAddress = null;
            beginSolver();
            return;
        }
        var supplies = sources.get(source);
        if (supply == supplies.size()) {
            source++;
            supply = 0;
            return;
        }
        var captured = supplies.get(supply++);
        if ((captured.key() == null) != (captured.amount() == 0)) {
            finish(Status.STALE);
            return;
        }
        var address = new Slot(captured.address(), captured.slot());
        var existing = byAddress.get(address);
        if (existing == null) {
            existing = new Physical(captured);
            byAddress.put(address, existing);
            physical.add(existing);
        } else if (!existing.sameImage(captured)) {
            finish(Status.STALE);
            return;
        }
        existing.views.putIfAbsent(new View(source, captured.selector()), captured);
    }

    private void beginSolver() {
        capacities = new long[physical.size()];
        quantities = new long[demands.size()];
        supply = row = 0;
        stage = Stage.CAPACITIES;
    }

    private void buildCapacity() {
        if (supply < physical.size()) {
            capacities[supply] = physical.get(supply).captured.amount();
            supply++;
        } else {
            stage = Stage.DEMANDS;
        }
    }

    private void buildDemand() {
        if (row < demands.size()) {
            var demand = demands.get(row);
            if (demand.source() >= sources.size()) {
                finish(Status.STALE);
                return;
            }
            quantities[row++] = sampled ? demand.sampledAmount() : demand.fullAmount();
            return;
        }
        solver = new ItemCapacityAllocation(capacities, quantities, this::matches);
        capacities = quantities = null;
        stage = Stage.SOLVE;
    }

    private boolean matches(int row, int supply) {
        var demand = demands.get(row);
        var actual = physical.get(supply);
        return actual.key != null && actual.views.containsKey(new View(demand.source(), demand.key().selector())) && demand.key().matchesValue(actual.key);
    }

    private void collectDebit() {
        if (row == demands.size()) {
            finish(Status.READY);
            return;
        }
        if (supply == physical.size()) {
            row++;
            supply = 0;
            return;
        }
        int selectedSupply = supply++;
        long amount = solver.allocated(row, selectedSupply);
        if (amount > 0) {
            var demand = demands.get(row);
            var view = physical.get(selectedSupply).views.get(new View(demand.source(), demand.key().selector()));
            if (view == null) {
                throw new IllegalStateException("Selected trigger input lost its source-qualified view");
            }
            selected.add(new Debit(demand.source(), view.hatch(), view.slot(), amount));
        }
    }

    private void finish(Status result) {
        if (solver != null) {
            solver.close();
            solver = null;
        }
        capacities = quantities = null;
        byAddress = null;
        physical = List.of();
        if (result != Status.READY) {
            selected = List.of();
        }
        status = result;
        stage = Stage.FINISHED;
    }

    @Override
    public void close() {
        finish(Status.STALE);
        closed = true;
        sources = List.of();
        demands = List.of();
    }
}
