package com.lw.modularmachine.machine.recipe.allocation;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;

/**
 * Implicit alternating-path capacity proof. Retains the established physical
 * order for callbacks and native item-only selection. Static large graphs use
 * the separate support-forest solver; its cycle cancellation cannot preserve
 * this policy's physical selection order.
 */
final class CanonicalItemCapacityAllocation {

    private enum Stage {
        INITIALIZE,
        ROW,
        CLEAR,
        SEARCH,
        TRACE,
        APPLY,
        FINISHED
    }

    private final long[] available;
    private final long[] required;
    private final ItemCapacityAllocation.Matches matches;
    private final Int2LongOpenHashMap[] flow;
    private final int[] parent;
    private final int[] queue;
    private Stage stage = Stage.INITIALIZE;
    private int initialize;
    private int row;
    private int clear;
    private int head;
    private int tail;
    private int scan;
    private int endpoint;
    private int path;
    private long amount;
    private boolean feasible;

    /** Arrays are transferred to this cursor and must not be mutated externally. */
    CanonicalItemCapacityAllocation(long[] available, long[] required, ItemCapacityAllocation.Matches matches) {
        this.available = available;
        this.required = required;
        this.matches = matches;
        flow = new Int2LongOpenHashMap[required.length];
        parent = new int[Math.addExact(required.length, available.length)];
        queue = new int[parent.length];
    }

    public boolean complete() {
        return stage == Stage.FINISHED;
    }

    public boolean feasible() {
        if (!complete()) {
            throw new IllegalStateException("Capacity allocation is still in progress");
        }
        return feasible;
    }

    public long allocated(int row, int supply) {
        if (!complete() || !feasible) {
            throw new IllegalStateException("No complete capacity allocation");
        }
        return flow[row].get(supply);
    }

    /** One array cell, residual edge, or path edge is visited per work unit. */
    public int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative capacity allocation budget");
        }
        int used = 0;
        while (!complete() && used < budget) {
            used++;
            switch (stage) {
                case INITIALIZE -> initialize();
                case ROW -> beginRow();
                case CLEAR -> clearSearch();
                case SEARCH -> search();
                case TRACE -> trace();
                case APPLY -> apply();
                case FINISHED -> throw new IllegalStateException("Completed capacity allocation");
            }
        }
        return used;
    }

    private void initialize() {
        if (initialize < required.length) {
            if (required[initialize] < 0) {
                throw new IllegalArgumentException("Negative demand");
            }
            flow[initialize++] = new Int2LongOpenHashMap();
        } else if (initialize - required.length < available.length) {
            if (available[initialize++ - required.length] < 0) {
                throw new IllegalArgumentException("Negative supply");
            }
        } else {
            stage = Stage.ROW;
        }
    }

    private void beginRow() {
        if (row == required.length) {
            feasible = true;
            stage = Stage.FINISHED;
        } else if (required[row] == 0) {
            row++;
        } else {
            clear = 0;
            stage = Stage.CLEAR;
        }
    }

    private void clearSearch() {
        if (clear < parent.length) {
            parent[clear++] = -1;
        } else {
            head = 0;
            tail = 1;
            scan = 0;
            queue[0] = row;
            parent[row] = row;
            stage = Stage.SEARCH;
        }
    }

    private void search() {
        if (head == tail) {
            stage = Stage.FINISHED;
            return;
        }
        int node = queue[head];
        if (node < required.length) {
            if (scan == available.length) {
                head++;
                scan = 0;
            } else {
                int supply = scan++;
                int next = required.length + supply;
                if (parent[next] == -1 && matches.test(node, supply)) {
                    parent[next] = node;
                    queue[tail++] = next;
                    if (available[supply] > 0) {
                        endpoint = next;
                        path = next;
                        amount = Math.min(required[row], available[supply]);
                        stage = Stage.TRACE;
                    }
                }
            }
        } else if (scan == row) {
            head++;
            scan = 0;
        } else {
            int next = scan++;
            if (parent[next] == -1 && flow[next].get(node - required.length) > 0) {
                parent[next] = node;
                queue[tail++] = next;
            }
        }
    }

    private void trace() {
        if (path == row) {
            path = endpoint;
            stage = Stage.APPLY;
        } else {
            int previous = parent[path];
            if (path < required.length) {
                amount = Math.min(amount, flow[path].get(previous - required.length));
            }
            path = previous;
        }
    }

    private void apply() {
        if (path == row) {
            required[row] -= amount;
            stage = Stage.ROW;
            return;
        }
        int previous = parent[path];
        if (path >= required.length) {
            flow[previous].addTo(path - required.length, amount);
            if (path == endpoint) {
                available[path - required.length] -= amount;
            }
        } else {
            int supply = previous - required.length;
            long value = flow[path].get(supply) - amount;
            if (value == 0) {
                flow[path].remove(supply);
            } else {
                flow[path].put(supply, value);
            }
        }
        path = previous;
    }
}
