package com.lw.modularmachine.machine.recipe.allocation;

import java.math.BigInteger;
import java.util.ArrayList;

/**
 * Internal allocation implementation.
 *
 * Internal exact receipt constraints for the shared item capacity solver. A
 * balancing demand can consume only ordinary supply, so every capped receipt
 * supply must be used by a real recipe row. Balancing rows never become debits.
 */
public final class PatternItemCapacityAllocation implements AutoCloseable {

    private enum Stage {
        SUPPLIES,
        DEMANDS,
        BALANCE,
        COPY,
        SOLVE,
        FINISHED
    }

    private record SupplyClass(Object ordinary, boolean receipt) {}

    private final long[] available;
    private final long[] required;
    private final long[] receiptRequired;
    private final ItemCapacityAllocation.Matches matches;
    private final Object[] originalKeys;
    private final Object[] equivalenceKeys;
    private final boolean canonical;
    private final ArrayList<Long> balancing = new ArrayList<>();
    private BigInteger balance = BigInteger.ZERO;
    private Stage stage = Stage.SUPPLIES;
    private int index;
    private long[] demands;
    private ItemCapacityAllocation solver;
    private boolean feasible;
    private boolean closed;

    @Override
    public void close() {
        closed = true;
        if (solver != null) {
            solver.close();
            solver = null;
        }
        demands = null;
        balancing.clear();
    }

    /** Internal cross-package access for recipe orchestration. */
    public PatternItemCapacityAllocation(long[] available, long[] required, long[] receiptRequired, ItemCapacityAllocation.Matches matches, Object[] equivalenceKeys, boolean canonical) {
        if (available.length != receiptRequired.length || equivalenceKeys != null && equivalenceKeys.length != available.length) {
            throw new IllegalArgumentException("Mismatched pattern capacity vectors");
        }
        this.available = available;
        this.required = required;
        this.receiptRequired = receiptRequired;
        this.matches = matches;
        originalKeys = equivalenceKeys;
        this.equivalenceKeys = equivalenceKeys == null ? null : new Object[equivalenceKeys.length];
        this.canonical = canonical;
    }

    /** Internal cross-package access for recipe orchestration. */
    public boolean complete() {
        return stage == Stage.FINISHED;
    }

    /** Internal cross-package access for recipe orchestration. */
    public boolean feasible() {
        if (!complete()) {
            throw new IllegalStateException("Pattern capacity proof is still in progress");
        }

        return feasible;
    }

    /** Internal cross-package access for recipe orchestration. */
    public long allocated(int row, int supply) {
        if (!feasible() || row < 0 || row >= required.length) {
            throw new IllegalStateException("No real pattern item allocation");
        }

        return solver.allocated(row, supply);
    }

    /** Internal cross-package access for recipe orchestration. */
    public int advance(int budget) {
        if (closed) {
            throw new IllegalStateException("Pattern capacity proof is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative pattern capacity budget");
        }
        int used = 0;
        while (!complete() && used < budget) {
            if (stage == Stage.SOLVE) {
                int work = solver.advance(budget - used);
                used += work;
                if (solver.complete()) {
                    feasible = solver.feasible();
                    stage = Stage.FINISHED;
                }
                if (work == 0) {
                    break;
                }
                continue;
            }
            used++;
            switch (stage) {
                case SUPPLIES -> captureSupply();
                case DEMANDS -> captureDemand();
                case BALANCE -> balanceDemand();
                case COPY -> copyDemand();
                default -> throw new IllegalStateException("Unexpected pattern capacity stage");
            }
        }

        return used;
    }

    private void captureSupply() {
        if (index == available.length) {
            index = 0;
            stage = Stage.DEMANDS;
            return;
        }
        if (available[index] < 0 || receiptRequired[index] < 0 || receiptRequired[index] > available[index] || receiptRequired[index] > 0 && receiptRequired[index] != available[index]) {
            stage = Stage.FINISHED;
            return;
        }
        balance = balance.add(BigInteger.valueOf(available[index]));
        if (originalKeys != null && originalKeys[index] != null) {
            equivalenceKeys[index] = new SupplyClass(originalKeys[index], receiptRequired[index] > 0);
        }
        index++;
    }

    private void captureDemand() {
        if (index == required.length) {
            stage = Stage.BALANCE;
            return;
        }
        if (required[index] < 0) {
            throw new IllegalArgumentException("Negative pattern item demand");
        }
        balance = balance.subtract(BigInteger.valueOf(required[index++]));
    }

    private void balanceDemand() {
        if (balance.signum() < 0) {
            stage = Stage.FINISHED;
        } else if (balance.signum() > 0) {
            long amount = balance.min(BigInteger.valueOf(Long.MAX_VALUE)).longValueExact();
            balancing.add(amount);
            balance = balance.subtract(BigInteger.valueOf(amount));
        } else {
            demands = new long[Math.addExact(required.length, balancing.size())];
            index = 0;
            stage = Stage.COPY;
        }
    }

    private void copyDemand() {
        if (index < demands.length) {
            demands[index] = index < required.length ? required[index] : balancing.get(index - required.length);
            index++;
            return;
        }
        ItemCapacityAllocation.Matches constrained = (row, supply) -> row < required.length ? matches.test(row, supply) : receiptRequired[supply] == 0;
        solver = canonical ? ItemCapacityAllocation.canonical(available, demands, constrained) : new ItemCapacityAllocation(available, demands, constrained, equivalenceKeys);
        stage = Stage.SOLVE;
    }
}
