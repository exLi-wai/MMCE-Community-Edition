package com.lw.modularmachine.machine.recipe.allocation;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

import java.util.Objects;

/**
 * Complete implicit capacity proof for fixed ordinary input choices. Every
 * augmentation is followed by budgeted cancellation of positive support cycles.
 * Completed augmentations retain a forest; even temporary support uses O(rows +
 * supplies) reusable edge slots. Canonical callback selection uses a separate
 * policy and must not consume this witness.
 */
final class SparseItemCapacityAllocation {

    /** Stable, row-ordered positive-flow cursor over a detached older witness. */
    interface Seed {

        int firstAllocation(int row);

        int nextAllocation(int edge);

        int allocationSupply(int edge);

        long allocationAmount(int edge);
    }

    private enum Stage {
        INITIALIZE,
        SEED,
        RETARGET_INITIALIZE,
        RETARGET,
        ROW,
        CLEAR_SEARCH,
        SEARCH,
        TRACE,
        APPLY,
        CLEAR_FOREST,
        FOREST_ROOT,
        FOREST_SEARCH,
        CYCLE_TRACE,
        CYCLE_APPLY,
        FINISHED
    }

    private final long[] available;
    private long[] required;
    private final ItemCapacityAllocation.Matches matches;
    private final Support support;
    private final int[] parent;
    private final int[] parentEdge;
    private final int[] queue;
    private final int[] color;
    private final int[] nextEdge;
    private final int[] cycle;
    private Stage stage = Stage.INITIALIZE;
    private Stage forestResume = Stage.ROW;
    private Seed seed;
    private int seedRow;
    private int seedEdge;
    private boolean seedRowReady;
    private int trimEdge;
    private boolean trimRowReady;
    private int initialize;
    private int row;
    private int clear;
    private int head;
    private int tail;
    private int activeNode = -1;
    private int scan;
    private int reverseEdge;
    private int endpoint;
    private int path;
    private long amount;
    private int root;
    private int depth;
    private int ancestor;
    private int cycleLength;
    private int cycleIndex;
    private int cycleCancellations;
    private boolean feasible;

    /** Transfers the detached arrays; callers must not mutate them during proof. */
    SparseItemCapacityAllocation(long[] available, long[] required, ItemCapacityAllocation.Matches matches) {
        this(available, required, matches, null);
    }

    /**
     * Seed import receives full supply capacities, not balances after the older
     * witness. Only flow still required by the new rows is retained.
     */
    SparseItemCapacityAllocation(long[] available, long[] required, ItemCapacityAllocation.Matches matches, Seed seed) {
        this.available = Objects.requireNonNull(available, "available");
        this.required = Objects.requireNonNull(required, "required");
        this.matches = Objects.requireNonNull(matches, "matches");
        this.seed = seed;
        int nodes = Math.addExact(required.length, available.length);
        support = new Support(nodes, required.length);
        parent = new int[nodes];
        parentEdge = new int[nodes];
        queue = new int[nodes];
        color = new int[nodes];
        nextEdge = new int[nodes];
        cycle = new int[nodes];
    }

    /**
     * Transfers another demand vector for this same captured supply/match model.
     * Both feasible and infeasible terminal proofs retain their positive flow.
     * Trimming and completion remain pending until the caller supplies work.
     */
    void retarget(long[] required) {
        Objects.requireNonNull(required, "required");
        if (!complete()) {
            throw new IllegalStateException("Sparse allocation is still in progress");
        }
        if (required.length != this.required.length) {
            throw new IllegalArgumentException("Retargeted allocation has different rows");
        }
        this.required = required;
        feasible = false;
        initialize = 0;
        row = 0;
        trimRowReady = false;
        stage = Stage.RETARGET_INITIALIZE;
    }

    boolean complete() {
        return stage == Stage.FINISHED;
    }

    boolean feasible() {
        if (!complete()) {
            throw new IllegalStateException("Sparse allocation is still in progress");
        }
        return feasible;
    }

    long allocated(int declaration, int supply) {
        requireWitness();

        return support.amount(declaration, supply);
    }

    int positiveEdgeCount() {
        return support.size;
    }

    int maximumPositiveEdgeCount() {
        return support.maximumSize;
    }

    int cycleCancellationCount() {
        return cycleCancellations;
    }

    // Intrusive half-edge cursors expose only the completed private witness. They
    // let physical expansion visit positive flow rather than rows * supplies.
    int firstAllocation(int declaration) {
        requireWitness();

        return support.first[declaration];
    }

    int nextAllocation(int edge) {
        requireWitness();

        return support.next[edge];
    }

    int allocationSupply(int edge) {
        requireWitness();

        return support.other(edge) - required.length;
    }

    long allocationAmount(int edge) {
        requireWitness();

        return support.amount(edge);
    }

    private void requireWitness() {
        if (!complete() || !feasible) {
            throw new IllegalStateException("No complete sparse allocation");
        }
    }

    /** Visits one node, implicit/positive edge, or path/cycle edge per work unit. */
    int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative sparse allocation budget");
        }
        int used = 0;
        while (!complete() && used < budget) {
            used++;
            switch (stage) {
                case INITIALIZE -> initialize();
                case SEED -> importSeed();
                case RETARGET_INITIALIZE -> initializeRetarget();
                case RETARGET -> trimRetarget();
                case ROW -> beginRow();
                case CLEAR_SEARCH -> clearSearch();
                case SEARCH -> search();
                case TRACE -> trace();
                case APPLY -> apply();
                case CLEAR_FOREST -> clearForest();
                case FOREST_ROOT -> forestRoot();
                case FOREST_SEARCH -> forestSearch();
                case CYCLE_TRACE -> traceCycle();
                case CYCLE_APPLY -> applyCycle();
                case FINISHED -> throw new IllegalStateException("Completed sparse allocation");
            }
        }

        return used;
    }

    private void initialize() {
        if (initialize < parent.length) {
            if (initialize < required.length) {
                if (required[initialize] < 0) {
                    throw new IllegalArgumentException("Negative demand");
                }
            } else if (available[initialize - required.length] < 0) {
                throw new IllegalArgumentException("Negative supply");
            }
            support.first[initialize++] = -1;
        } else {
            stage = seed == null ? Stage.ROW : Stage.SEED;
        }
    }

    private void importSeed() {
        if (seedRow == required.length) {
            seed = null;
            row = 0;
            stage = Stage.ROW;
        } else if (!seedRowReady) {
            seedEdge = seed.firstAllocation(seedRow);
            seedRowReady = true;
        } else if (seedEdge == -1) {
            seedRow++;
            seedRowReady = false;
        } else {
            int supply = seed.allocationSupply(seedEdge);
            long count = seed.allocationAmount(seedEdge);
            seedEdge = seed.nextAllocation(seedEdge);
            if (supply < 0 || supply >= available.length || count < 0) {
                throw new IllegalArgumentException("Invalid allocation seed edge");
            }
            long retain = Math.min(required[seedRow], count);
            if (retain > 0) {
                if (retain > available[supply] || !matches.test(seedRow, supply)) {
                    throw new IllegalArgumentException("Allocation seed exceeds eligible capacity");
                }
                support.add(seedRow, supply, retain);
                available[supply] -= retain;
                required[seedRow] -= retain;
                // Importing even a dense old witness must never exceed the support
                // bound. Normalize after each retained edge before importing another.
                forestResume = Stage.SEED;
                clear = 0;
                stage = Stage.CLEAR_FOREST;
            }
        }
    }

    private void initializeRetarget() {
        if (initialize == required.length) {
            stage = Stage.RETARGET;
        } else if (required[initialize++] < 0) {
            throw new IllegalArgumentException("Negative demand");
        }
    }

    private void trimRetarget() {
        if (row == required.length) {
            row = 0;
            stage = Stage.ROW;
        } else if (!trimRowReady) {
            trimEdge = support.first[row];
            trimRowReady = true;
        } else if (trimEdge == -1) {
            row++;
            trimRowReady = false;
        } else {
            int edge = trimEdge;
            trimEdge = support.next[edge];
            long count = support.amount(edge);
            long retain = Math.min(required[row], count);
            long refund = count - retain;
            required[row] -= retain;
            if (refund > 0) {
                int supply = support.other(edge) - required.length;
                available[supply] = Math.addExact(available[supply], refund);
                support.change(edge, -refund);
            }
            // Removing support edges preserves the forest. No matcher inspection or
            // full rebuild is needed when the retained flow satisfies the new rows.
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
            stage = Stage.CLEAR_SEARCH;
        }
    }

    private void clearSearch() {
        if (clear < parent.length) {
            parent[clear++] = -1;
        } else {
            head = 0;
            tail = 1;
            queue[0] = row;
            parent[row] = row;
            activeNode = -1;
            stage = Stage.SEARCH;
        }
    }

    private void search() {
        if (head == tail) {
            stage = Stage.FINISHED;
            return;
        }
        int node = queue[head];
        if (activeNode != node) {
            activeNode = node;
            scan = 0;
            reverseEdge = support.first[node];
        }
        if (node < required.length) {
            searchSupply(node);
        } else if (reverseEdge == -1) {
            head++;
        } else {
            int edge = reverseEdge;
            reverseEdge = support.next[edge];
            int next = support.other(edge);
            if (parent[next] == -1) {
                parent[next] = node;
                queue[tail++] = next;
            }
        }
    }

    private void searchSupply(int declaration) {
        if (scan == available.length) {
            head++;
            return;
        }
        int supply = scan++;
        int next = required.length + supply;
        if (parent[next] == -1 && matches.test(declaration, supply)) {
            parent[next] = declaration;
            queue[tail++] = next;
            if (available[supply] > 0) {
                endpoint = next;
                path = next;
                amount = Math.min(required[row], available[supply]);
                stage = Stage.TRACE;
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
                amount = Math.min(amount, support.amount(path, previous - required.length));
            }
            path = previous;
        }
    }

    private void apply() {
        if (path == row) {
            required[row] -= amount;
            clear = 0;
            forestResume = Stage.ROW;
            stage = Stage.CLEAR_FOREST;
            return;
        }
        int previous = parent[path];
        if (path >= required.length) {
            support.add(previous, path - required.length, amount);
            if (path == endpoint) {
                available[path - required.length] -= amount;
            }
        } else {
            support.add(path, previous - required.length, -amount);
        }
        path = previous;
    }

    private void clearForest() {
        if (clear < parent.length) {
            color[clear] = 0;
            parent[clear++] = -1;
        } else {
            root = 0;
            stage = Stage.FOREST_ROOT;
        }
    }

    private void forestRoot() {
        if (root == parent.length) {
            stage = forestResume;
        } else {
            int node = root++;
            if (color[node] == 0 && support.first[node] != -1) {
                parent[node] = node;
                color[node] = 1;
                nextEdge[node] = support.first[node];
                depth = 0;
                queue[0] = node;
                stage = Stage.FOREST_SEARCH;
            }
        }
    }

    private void forestSearch() {
        int node = queue[depth];
        int edge = nextEdge[node];
        if (edge == -1) {
            color[node] = 2;
            if (depth == 0) {
                stage = Stage.FOREST_ROOT;
            } else {
                depth--;
            }
            return;
        }
        nextEdge[node] = support.next[edge];
        int next = support.other(edge);
        if (next == parent[node] || color[next] == 2) {
            return;
        }
        if (color[next] == 0) {
            parent[next] = node;
            parentEdge[next] = edge;
            color[next] = 1;
            nextEdge[next] = support.first[next];
            queue[++depth] = next;
        } else {
            // An undirected DFS edge to an active ancestor closes an even cycle.
            // Removing alternate minima preserves every row and supply marginal.
            ancestor = next;
            cycle[0] = edge;
            cycleLength = 1;
            amount = support.amount(edge);
            path = node;
            stage = Stage.CYCLE_TRACE;
        }
    }

    private void traceCycle() {
        if (path == ancestor) {
            if (cycleLength < 4 || (cycleLength & 1) != 0) {
                throw new IllegalStateException("Invalid bipartite support cycle");
            }
            cycleIndex = 0;
            stage = Stage.CYCLE_APPLY;
        } else {
            int edge = parentEdge[path];
            if ((cycleLength & 1) == 0) {
                amount = Math.min(amount, support.amount(edge));
            }
            cycle[cycleLength++] = edge;
            path = parent[path];
        }
    }

    private void applyCycle() {
        if (cycleIndex == cycleLength) {
            if (cycleCancellations < Integer.MAX_VALUE) {
                cycleCancellations++;
            }
            // Any removed edge invalidates DFS links. Restart the budgeted scan;
            // each cancellation deletes a positive edge and creates none.
            clear = 0;
            stage = Stage.CLEAR_FOREST;
        } else {
            int ordinal = cycleIndex++;
            support.change(cycle[ordinal], (ordinal & 1) == 0 ? -amount : amount);
        }
    }

    /** Fixed-capacity intrusive support; deleted edge slots are immediately reused. */
    private static final class Support {

        private final int rows;
        private final int[] first;
        private final int[] vertex;
        private final int[] next;
        private final int[] previous;
        private final long[] count;
        private final Long2IntOpenHashMap byPair;
        private int unused;
        private int free = -1;
        private int size;
        private int maximumSize;

        private Support(int nodes, int rows) {
            this.rows = rows;
            // A forest has at most nodes-1 edges. One simple augmentation can add at
            // most another nodes-1 before cycle cancellation returns to a forest.
            int edges = nodes < 2 ? 0 : Math.multiplyExact(nodes - 1, 2);
            int halves = Math.multiplyExact(edges, 2);
            first = new int[nodes];
            vertex = new int[halves];
            next = new int[halves];
            previous = new int[halves];
            count = new long[edges];
            byPair = new Long2IntOpenHashMap(edges);
            byPair.defaultReturnValue(-1);
        }

        private static long pair(int row, int supply) {
            return ((long) row << 32) | (supply & 0xffff_ffffL);
        }

        private long amount(int row, int supply) {
            int edge = byPair.get(pair(row, supply));

            return edge == -1 ? 0 : count[edge];
        }

        private long amount(int half) {
            return count[half >>> 1];
        }

        private int other(int half) {
            return vertex[half ^ 1];
        }

        private void add(int row, int supply, long delta) {
            long key = pair(row, supply);
            int edge = byPair.get(key);
            if (edge != -1) {
                change(edge * 2, delta);
            } else {
                if (delta <= 0) {
                    throw new IllegalStateException("Missing reverse support edge");
                }
                if (free != -1) {
                    edge = free;
                    free = next[edge * 2];
                } else {
                    if (unused == count.length) {
                        throw new IllegalStateException("Support exceeded its linear edge bound");
                    }
                    edge = unused++;
                }
                count[edge] = delta;
                link(edge * 2, row);
                link(edge * 2 + 1, rows + supply);
                byPair.put(key, edge);
                maximumSize = Math.max(maximumSize, ++size);
            }
        }

        private void link(int half, int node) {
            vertex[half] = node;
            previous[half] = -1;
            next[half] = first[node];
            if (first[node] != -1) {
                previous[first[node]] = half;
            }
            first[node] = half;
        }

        private void change(int half, long delta) {
            int edge = half >>> 1;
            long value = Math.addExact(count[edge], delta);
            if (value < 0) {
                throw new IllegalStateException("Negative support flow");
            }
            count[edge] = value;
            if (value == 0) {
                int row = vertex[edge * 2];
                int supply = vertex[edge * 2 + 1] - rows;
                byPair.remove(pair(row, supply));
                unlink(edge * 2);
                unlink(edge * 2 + 1);
                next[edge * 2] = free;
                free = edge;
                size--;
            }
        }

        private void unlink(int half) {
            if (previous[half] == -1) {
                first[vertex[half]] = next[half];
            } else {
                next[previous[half]] = next[half];
            }
            if (next[half] != -1) {
                previous[next[half]] = previous[half];
            }
        }
    }
}
