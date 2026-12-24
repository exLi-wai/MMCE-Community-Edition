package com.lw.modularmachine.machine.recipe.allocation;

import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Detached, resumable static capacity proof. Equivalent supplies are compressed,
 * forced single-group rows are eliminated, independent components are solved
 * separately, and overlapping components use a nonrecursive Dinic network.
 * Only the final witness names physical supplies.
 * This cursor neither captures inventory nor authorizes a payment.
 * Owners must close abandoned or consumed cursors. A zero-work advance can
 * mean shared memory admission is pending; the enclosing owner must yield.
 */
public final class ItemCapacityAllocation implements AutoCloseable {

    @FunctionalInterface
    public interface Matches {

        boolean test(int row, int supply);
    }

    private enum Stage {
        INITIALIZE_ROWS,
        GROUP_SUPPLIES,
        SINGLE_ROW,
        SINGLE_SUPPLY,
        MATCHES,
        INITIALIZE_UNIQUE,
        UNIQUE,
        UNIQUE_MATCH,
        EXHAUSTED,
        COMPACT_ROWS,
        COMPACT_GROUPS,
        COMPONENT,
        DISCOVER,
        SIMPLE,
        NETWORK_NODES,
        NETWORK_EDGES,
        LEVELS,
        BFS,
        PATH,
        APPLY,
        VERIFY,
        COLLECT,
        RELEASE,
        IMPLICIT_INITIALIZE,
        IMPLICIT,
        RETARGET,
        RETARGET_SIMPLE_ROWS,
        RETARGET_CAPACITY,
        EXPAND,
        FINISHED
    }

    // Bound derived adjacency retention, not the number of legal matches. Larger
    // problems continue through implicit matching and a linear support forest.
    private static final int MAXIMUM_MATCH_EDGES = 32_768;

    private static final class Edge {

        private final int target;
        private long remaining;

        private Edge(int target, long remaining) {
            this.target = target;
            this.remaining = remaining;
        }
    }

    private final long[] available;
    private long[] required;
    private long[] physicalRemaining;
    private final Matches matches;
    private final Object[] equivalenceKeys;
    private final int maximumMatchEdges;
    private CanonicalItemCapacityAllocation canonical;
    private final boolean canonicalPolicy;
    private final ItemSolverMemoryAdmission.Request memory;
    private boolean initialized;
    private boolean closed;
    private Int2LongOpenHashMap[] flow;
    private Int2LongOpenHashMap[] groupFlow;
    private Map<Object, Integer> equivalentGroups = new HashMap<>();
    private final IntArrayList representatives = new IntArrayList();
    private final LongArrayList capacity = new LongArrayList();
    private final LongArrayList originalCapacity = new LongArrayList();
    private final IntArrayList firstMember = new IntArrayList();
    private final IntArrayList originalFirstMember = new IntArrayList();
    private final IntArrayList lastMember = new IntArrayList();
    private int[] nextMember;
    private IntArrayList[] rowMatches;
    private ArrayList<IntArrayList> groupMatches = new ArrayList<>();
    private boolean[] visited;
    private int[] queue;
    private int[] liveDegree;
    private int compactSize;
    private IntArrayList componentRows;
    private IntArrayList componentGroups;
    private BigInteger componentDemand;
    private BigInteger componentCapacity;
    private long componentEdges;
    private int matchEdges;
    private int componentScan;
    private int positiveRows;
    private int onlyRow;
    private int index;
    private int row;
    private int group;
    private int head;
    private int tail;
    private int scan;
    private Stage stage = Stage.INITIALIZE_ROWS;
    private boolean feasible;
    private IntArrayList[] adjacency;
    private ArrayList<Edge> edges;
    private IntArrayList networkNodes;
    private int[] level;
    private int[] currentArc;
    private int[] pathNodes;
    private int[] pathEdges;
    private long[] bottleneck;
    private int source;
    private int sink;
    private int depth;
    private int applyIndex;
    private long amount;
    private long[] implicitCapacity;
    private SparseItemCapacityAllocation implicit;
    private int implicitEdge;
    private boolean implicitRowReady;
    private ObjectIterator<Int2LongMap.Entry> expansion;

    /** Arrays are transferred to this cursor and must not be mutated externally. */
    public ItemCapacityAllocation(long[] available, long[] required, Matches matches) {
        this(available, required, matches, (Object[]) null);
    }

    /**
     * Equal nonnull keys certify identical eligibility and ordinary payment
     * semantics for every participating row. Exact identity and source/view
     * qualifications belong in that key. Null keys remain separate supplies.
     */
    public ItemCapacityAllocation(long[] available, long[] required, Matches matches, Object[] equivalenceKeys) {
        this(available, required, matches, equivalenceKeys, MAXIMUM_MATCH_EDGES);
    }

    ItemCapacityAllocation(long[] available, long[] required, Matches matches, Object[] equivalenceKeys, int maximumMatchEdges) {
        this(available, required, matches, equivalenceKeys, maximumMatchEdges, ItemSolverMemoryAdmission.SHARED);
    }

    ItemCapacityAllocation(long[] available, long[] required, Matches matches, Object[] equivalenceKeys, int maximumMatchEdges, ItemSolverMemoryAdmission.Pool pool) {
        this(available, required, matches, equivalenceKeys, maximumMatchEdges, pool, false);
    }

    private ItemCapacityAllocation(long[] available, long[] required, Matches matches, Object[] equivalenceKeys, int maximumMatchEdges, ItemSolverMemoryAdmission.Pool pool, boolean canonicalPolicy) {
        this.available = Objects.requireNonNull(available, "available");
        this.required = Objects.requireNonNull(required, "required");
        this.matches = Objects.requireNonNull(matches, "matches");
        if ((equivalenceKeys != null && equivalenceKeys.length != available.length) || maximumMatchEdges < 0) {
            throw new IllegalArgumentException("Invalid supply grouping or adjacency limit");
        }
        this.equivalenceKeys = equivalenceKeys;
        this.canonicalPolicy = canonicalPolicy;
        long denseBytes = ItemSolverMemoryAdmission.denseBytes(available.length, required.length, maximumMatchEdges);
        boolean implicitOnly = !canonicalPolicy && denseBytes > ItemSolverMemoryAdmission.DENSE_SOLVER_BYTES;
        this.maximumMatchEdges = implicitOnly ? 0 : maximumMatchEdges;
        long bytes;
        if (canonicalPolicy) {
            bytes = ItemSolverMemoryAdmission.canonicalBytes(available.length, required.length);
        } else {
            bytes = implicitOnly ? ItemSolverMemoryAdmission.linearBytes(available.length, required.length) : denseBytes;
        }
        memory = Objects.requireNonNull(pool, "pool").request(bytes, this::releaseArrays);
    }

    /**
     * Callback inputs retain the established canonical alternating-path order.
     * Internal cross-package access for recipe orchestration.
     */
    public static ItemCapacityAllocation canonical(long[] available, long[] required, Matches matches) {
        return new ItemCapacityAllocation(available, required, matches, null, 0, ItemSolverMemoryAdmission.SHARED, true);
    }

    public boolean complete() {
        return canonicalPolicy ? canonical != null && canonical.complete() : stage == Stage.FINISHED;
    }

    /** Internal cross-package access for recipe orchestration. */
    public boolean reusable() {
        return !closed && memory.active() && complete() && !canonicalPolicy;
    }

    /** Internal cross-package access for recipe orchestration. */
    public void retainForReuse() {
        if (!reusable() || !memory.acquire()) {
            throw new IllegalStateException("Item allocation warm witness was reclaimed");
        }
    }

    /**
     * Only after the caller has copied every physical slice out of this witness.
     * Internal cross-package access for recipe orchestration.
     */
    public void cacheForReuse() {
        if (!complete()) {
            throw new IllegalStateException("An active witness cannot become a reclaimable cache");
        }
        memory.cache();
    }

    @Override
    public void close() {
        memory.close();
        releaseArrays();
    }

    private void releaseArrays() {
        closed = true;
        physicalRemaining = null;
        flow = null;
        groupFlow = null;
        nextMember = null;
        rowMatches = null;
        groupMatches = null;
        equivalentGroups = null;
        visited = null;
        queue = null;
        liveDegree = null;
        componentRows = null;
        componentGroups = null;
        adjacency = null;
        edges = null;
        networkNodes = null;
        level = null;
        currentArc = null;
        pathNodes = null;
        pathEdges = null;
        bottleneck = null;
        implicitCapacity = null;
        implicit = null;
        canonical = null;
        expansion = null;
        representatives.clear();
        representatives.trim();
        capacity.clear();
        capacity.trim();
        originalCapacity.clear();
        originalCapacity.trim();
        firstMember.clear();
        firstMember.trim();
        originalFirstMember.clear();
        originalFirstMember.trim();
        lastMember.clear();
        lastMember.trim();
    }

    public boolean feasible() {
        if (!complete()) {
            throw new IllegalStateException("Capacity allocation is still in progress");
        }
        return canonical == null ? feasible : canonical.feasible();
    }

    public long allocated(int row, int supply) {
        if (closed || !complete() || !feasible()) {
            throw new IllegalStateException("No complete capacity allocation");
        }
        return canonical == null ? flow[row].get(supply) : canonical.allocated(row, supply);
    }

    /**
     * Reuses the fixed eligibility and compressed supplies after a complete probe.
     * The new demand array is transferred; trimming and continuation consume the
     * next advance budget. Canonical callback selection always starts clean.
     */
    public void retarget(long[] required) {
        Objects.requireNonNull(required, "required");
        if (!reusable()) {
            throw new IllegalStateException("Only completed static allocations can change demand");
        }
        if (required.length != this.required.length) {
            throw new IllegalArgumentException("Demand row count changed");
        }
        memory.acquire();
        this.required = required;
        feasible = false;
        index = 0;
        positiveRows = 0;
        onlyRow = -1;
        row = 0;
        group = 0;
        amount = 0;
        expansion = null;
        implicitRowReady = false;
        rowMatches = null;
        groupMatches = null;
        adjacency = null;
        edges = null;
        visited = null;
        queue = null;
        liveDegree = null;
        componentRows = null;
        componentGroups = null;
        networkNodes = null;
        level = null;
        currentArc = null;
        pathNodes = null;
        pathEdges = null;
        bottleneck = null;
        stage = Stage.RETARGET;
    }

    /** One node, match/residual edge, path update, or physical slice per work unit. */
    public int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative capacity allocation budget");
        }
        if (closed) {
            throw new IllegalStateException("Item capacity allocation is closed");
        }
        if (budget == 0 || complete()) {
            return 0;
        }
        if (!memory.acquire()) {
            return 0;
        }
        try {
            return advanceAdmitted(budget);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private int advanceAdmitted(int budget) {
        if (!initialized) {
            initialized = true;
            if (canonicalPolicy) {
                canonical = new CanonicalItemCapacityAllocation(available, required, matches);
            } else {
                physicalRemaining = new long[available.length];
                flow = new Int2LongOpenHashMap[required.length];
                groupFlow = new Int2LongOpenHashMap[required.length];
                rowMatches = new IntArrayList[required.length];
                nextMember = new int[available.length];
            }
        }
        if (canonical != null) {
            return canonical.advance(budget);
        }
        int used = 0;
        while (!complete() && used < budget) {
            if (stage == Stage.IMPLICIT && !implicit.complete()) {
                used += implicit.advance(budget - used);
                continue;
            }
            used++;
            switch (stage) {
                case INITIALIZE_ROWS -> initializeRow();
                case GROUP_SUPPLIES -> groupSupply();
                case SINGLE_ROW -> singleRow();
                case SINGLE_SUPPLY -> singleSupply();
                case MATCHES -> match();
                case INITIALIZE_UNIQUE -> initializeUnique();
                case UNIQUE -> claimUnique();
                case UNIQUE_MATCH -> allocateUnique();
                case EXHAUSTED -> exhaustGroup();
                case COMPACT_ROWS -> compactRow();
                case COMPACT_GROUPS -> compactGroup();
                case COMPONENT -> beginComponent();
                case DISCOVER -> discover();
                case SIMPLE -> simple();
                case NETWORK_NODES -> networkNode();
                case NETWORK_EDGES -> networkEdge();
                case LEVELS -> initializeLevel();
                case BFS -> breadthFirst();
                case PATH -> findPath();
                case APPLY -> applyPath();
                case VERIFY -> verifyComponent();
                case COLLECT -> collectFlow();
                case RELEASE -> releaseNode();
                case IMPLICIT_INITIALIZE -> initializeImplicit();
                case IMPLICIT -> finishImplicit();
                case RETARGET -> retarget();
                case RETARGET_SIMPLE_ROWS -> retargetSimpleRow();
                case RETARGET_CAPACITY -> retargetCapacity();
                case EXPAND -> expand();
                case FINISHED -> throw new IllegalStateException("Completed capacity allocation");
            }
        }

        return used;
    }

    private void initializeRow() {
        if (index == required.length) {
            index = 0;
            stage = Stage.GROUP_SUPPLIES;
        } else {
            if (required[index] < 0) {
                throw new IllegalArgumentException("Negative demand");
            }
            if (required[index] > 0) {
                positiveRows++;
                onlyRow = index;
            }
            flow[index] = new Int2LongOpenHashMap();
            groupFlow[index] = new Int2LongOpenHashMap();
            rowMatches[index++] = new IntArrayList();
        }
    }

    private void groupSupply() {
        if (index == available.length) {
            equivalentGroups = null;
            index = 0;
            if (positiveRows == 0) {
                feasible = true;
                stage = Stage.FINISHED;
            } else if (positiveRows == 1) {
                row = onlyRow;
                stage = Stage.SINGLE_ROW;
            } else if (representatives.size() == 1) {
                stage = Stage.SINGLE_SUPPLY;
            } else {
                stage = Stage.MATCHES;
            }
            return;
        }
        int supply = index++;
        long count = available[supply];
        if (count < 0) {
            throw new IllegalArgumentException("Negative supply");
        }
        nextMember[supply] = -1;
        physicalRemaining[supply] = count;
        if (count == 0) {
            return;
        }
        var key = equivalenceKeys == null ? null : equivalenceKeys[supply];
        var previous = key == null ? null : equivalentGroups.get(key);
        // Split before overflow; multiple demands may legitimately sum above long.
        if (previous != null && count <= Long.MAX_VALUE - capacity.getLong(previous)) {
            int previousGroup = previous;
            nextMember[lastMember.getInt(previousGroup)] = supply;
            lastMember.set(previousGroup, supply);
            capacity.set(previousGroup, capacity.getLong(previousGroup) + count);
            originalCapacity.set(previousGroup, capacity.getLong(previousGroup));
        } else {
            int next = representatives.size();
            representatives.add(supply);
            capacity.add(count);
            originalCapacity.add(count);
            firstMember.add(supply);
            originalFirstMember.add(supply);
            lastMember.add(supply);
            groupMatches.add(new IntArrayList());
            if (key != null) {
                equivalentGroups.put(key, next);
            }
        }
    }

    private void singleRow() {
        if (required[row] == 0) {
            beginExpansion();
        } else if (group == representatives.size()) {
            stage = Stage.FINISHED;
        } else {
            int supply = group++;
            if (matches.test(row, representatives.getInt(supply))) {
                long take = Math.min(required[row], capacity.getLong(supply));
                groupFlow[row].put(supply, take);
                required[row] -= take;
            }
        }
    }

    private void singleSupply() {
        if (row == required.length) {
            beginExpansion();
        } else {
            long count = required[row];
            if (count > 0) {
                if (count > capacity.getLong(0) || !matches.test(row, representatives.getInt(0))) {
                    stage = Stage.FINISHED;
                    return;
                }
                groupFlow[row].put(0, count);
                capacity.set(0, capacity.getLong(0) - count);
            }
            row++;
        }
    }

    private void beginExpansion() {
        row = 0;
        group = 0;
        amount = 0;
        stage = Stage.EXPAND;
    }

    private void match() {
        if (row == required.length) {
            int nodes = Math.addExact(required.length, representatives.size());
            visited = new boolean[nodes];
            queue = new int[Math.addExact(nodes, 2)];
            liveDegree = new int[required.length];
            row = 0;
            group = 0;
            head = 0;
            tail = 0;
            stage = Stage.INITIALIZE_UNIQUE;
        } else if (required[row] == 0 || group == representatives.size()) {
            row++;
            group = 0;
        } else {
            int supplyGroup = group++;
            if (matches.test(row, representatives.getInt(supplyGroup))) {
                if (matchEdges == maximumMatchEdges) {
                    // Discard derived adjacency, never legal inputs. The implicit proof
                    // enumerates every match and keeps positive support as a forest.
                    rowMatches = null;
                    groupMatches = null;
                    implicitCapacity = new long[representatives.size()];
                    index = 0;
                    stage = Stage.IMPLICIT_INITIALIZE;
                } else {
                    rowMatches[row].add(supplyGroup);
                    groupMatches.get(supplyGroup).add(row);
                    matchEdges++;
                }
            }
        }
    }

    private void initializeUnique() {
        if (row == required.length) {
            stage = Stage.UNIQUE;
            return;
        }
        int declaration = row++;
        if (required[declaration] == 0) {
            return;
        }
        int degree = rowMatches[declaration].size();
        liveDegree[declaration] = degree;
        if (degree == 0) {
            liveDegree = null;
            stage = Stage.FINISHED;
        } else if (degree == 1) {
            queue[tail++] = declaration;
        }
    }

    private void claimUnique() {
        if (head == tail) {
            liveDegree = null;
            row = 0;
            scan = 0;
            compactSize = 0;
            stage = tail == 0 ? Stage.COMPONENT : Stage.COMPACT_ROWS;
        } else {
            row = queue[head++];
            scan = 0;
            stage = Stage.UNIQUE_MATCH;
        }
    }

    private void allocateUnique() {
        int supply = rowMatches[row].getInt(scan++);
        long remaining = capacity.getLong(supply);
        if (remaining == 0) {
            return;
        }
        // Every feasible witness pays this entire row from its only live group.
        // Supply-only degree one does not imply a forced payment: excess is legal.
        long count = required[row];
        if (count > remaining) {
            liveDegree = null;
            stage = Stage.FINISHED;
            return;
        }
        groupFlow[row].put(supply, count);
        required[row] = 0;
        capacity.set(supply, remaining - count);
        if (remaining == count) {
            group = supply;
            scan = 0;
            stage = Stage.EXHAUSTED;
        } else {
            stage = Stage.UNIQUE;
        }
    }

    private void exhaustGroup() {
        var neighbors = groupMatches.get(group);
        if (scan == neighbors.size()) {
            stage = Stage.UNIQUE;
            return;
        }
        int declaration = neighbors.getInt(scan++);
        if (required[declaration] == 0) {
            return;
        }
        int degree = --liveDegree[declaration];
        if (degree == 0) {
            liveDegree = null;
            stage = Stage.FINISHED;
        } else if (degree == 1) {
            queue[tail++] = declaration;
        }
    }

    private void compactRow() {
        if (row == required.length) {
            group = 0;
            scan = 0;
            compactSize = 0;
            stage = Stage.COMPACT_GROUPS;
            return;
        }
        var neighbors = rowMatches[row];
        if (required[row] == 0) {
            neighbors.clear();
            row++;
        } else if (scan == neighbors.size()) {
            neighbors.size(compactSize);
            row++;
            scan = 0;
            compactSize = 0;
        } else {
            int supply = neighbors.getInt(scan++);
            if (capacity.getLong(supply) > 0) {
                neighbors.set(compactSize++, supply);
            }
        }
    }

    private void compactGroup() {
        if (group == representatives.size()) {
            row = 0;
            group = 0;
            stage = Stage.COMPONENT;
            return;
        }
        var neighbors = groupMatches.get(group);
        if (capacity.getLong(group) == 0) {
            neighbors.clear();
            group++;
        } else if (scan == neighbors.size()) {
            neighbors.size(compactSize);
            group++;
            scan = 0;
            compactSize = 0;
        } else {
            int declaration = neighbors.getInt(scan++);
            if (required[declaration] > 0) {
                neighbors.set(compactSize++, declaration);
            }
        }
    }

    private void beginComponent() {
        if (componentScan == required.length) {
            beginExpansion();
        } else {
            int next = componentScan++;
            if (required[next] > 0 && !visited[next]) {
                if (rowMatches[next].isEmpty()) {
                    stage = Stage.FINISHED;
                    return;
                }
                componentRows = new IntArrayList();
                componentGroups = new IntArrayList();
                componentDemand = BigInteger.ZERO;
                componentCapacity = BigInteger.ZERO;
                componentEdges = 0;
                head = 0;
                tail = 1;
                scan = -1;
                queue[0] = next;
                visited[next] = true;
                stage = Stage.DISCOVER;
            }
        }
    }

    private void discover() {
        if (head == tail) {
            if (componentCapacity.compareTo(componentDemand) < 0) {
                stage = Stage.FINISHED;
                return;
            }
            row = 0;
            group = 0;
            if (componentEdges == (long) componentRows.size() * componentGroups.size()) {
                // Complete bipartite components include a single row and every
                // noncompeting component. Total capacity is sufficient here.
                stage = Stage.SIMPLE;
            } else {
                beginNetwork();
            }
            return;
        }
        int node = queue[head];
        boolean isRow = node < required.length;
        var neighbors = isRow ? rowMatches[node] : groupMatches.get(node - required.length);
        if (scan == -1) {
            if (isRow) {
                componentRows.add(node);
                componentDemand = componentDemand.add(BigInteger.valueOf(required[node]));
                componentEdges += neighbors.size();
            } else {
                componentGroups.add(node - required.length);
                componentCapacity = componentCapacity.add(BigInteger.valueOf(capacity.getLong(node - required.length)));
            }
            scan = 0;
        } else if (scan == neighbors.size()) {
            head++;
            scan = -1;
        } else {
            int next = neighbors.getInt(scan++);
            if (isRow) {
                next += required.length;
            }
            if (!visited[next]) {
                visited[next] = true;
                queue[tail++] = next;
            }
        }
    }

    private void simple() {
        if (row == componentRows.size()) {
            stage = Stage.COMPONENT;
            return;
        }
        int declaration = componentRows.getInt(row);
        if (required[declaration] == 0) {
            row++;
        } else {
            int supply = componentGroups.getInt(group);
            long take = Math.min(required[declaration], capacity.getLong(supply));
            if (take == 0) {
                group++;
            } else {
                groupFlow[declaration].put(supply, take);
                required[declaration] -= take;
                capacity.set(supply, capacity.getLong(supply) - take);
            }
        }
    }

    private void beginNetwork() {
        source = required.length + representatives.size();
        sink = source + 1;
        if (adjacency == null) {
            int nodes = Math.addExact(sink, 1);
            adjacency = new IntArrayList[nodes];
            level = new int[nodes];
            currentArc = new int[nodes];
            pathNodes = new int[nodes];
            pathEdges = new int[nodes];
            bottleneck = new long[nodes];
        }
        edges = new ArrayList<>();
        networkNodes = new IntArrayList();
        adjacency[source] = new IntArrayList();
        adjacency[sink] = new IntArrayList();
        networkNodes.add(source);
        networkNodes.add(sink);
        index = 0;
        stage = Stage.NETWORK_NODES;
    }

    private void networkNode() {
        int node;
        if (index < componentRows.size()) {
            node = componentRows.getInt(index++);
        } else if (index - componentRows.size() < componentGroups.size()) {
            node = required.length + componentGroups.getInt(index++ - componentRows.size());
        } else {
            row = 0;
            group = -1;
            stage = Stage.NETWORK_EDGES;
            return;
        }
        adjacency[node] = new IntArrayList();
        networkNodes.add(node);
    }

    private void networkEdge() {
        if (row < componentRows.size()) {
            int declaration = componentRows.getInt(row);
            if (group == -1) {
                addEdge(source, declaration, required[declaration]);
                group = 0;
            } else if (group == rowMatches[declaration].size()) {
                row++;
                group = -1;
            } else {
                int supply = rowMatches[declaration].getInt(group++);
                addEdge(declaration, required.length + supply, Long.MAX_VALUE);
            }
        } else if (row - componentRows.size() < componentGroups.size()) {
            int supply = componentGroups.getInt(row++ - componentRows.size());
            addEdge(required.length + supply, sink, capacity.getLong(supply));
        } else {
            index = 0;
            stage = Stage.LEVELS;
        }
    }

    private void addEdge(int from, int to, long count) {
        int id = edges.size();
        edges.add(new Edge(to, count));
        edges.add(new Edge(from, 0));
        adjacency[from].add(id);
        adjacency[to].add(id + 1);
    }

    private void initializeLevel() {
        if (index < networkNodes.size()) {
            int node = networkNodes.getInt(index++);
            level[node] = -1;
            currentArc[node] = 0;
        } else {
            level[source] = 0;
            head = 0;
            tail = 1;
            queue[0] = source;
            scan = 0;
            stage = Stage.BFS;
        }
    }

    private void breadthFirst() {
        if (head == tail) {
            if (level[sink] == -1) {
                index = 0;
                stage = Stage.VERIFY;
            } else {
                depth = 0;
                pathNodes[0] = source;
                bottleneck[0] = Long.MAX_VALUE;
                stage = Stage.PATH;
            }
            return;
        }
        int node = queue[head];
        if (node == sink || scan == adjacency[node].size()) {
            head++;
            scan = 0;
        } else {
            var edge = edges.get(adjacency[node].getInt(scan++));
            if (edge.remaining > 0 && level[edge.target] == -1) {
                level[edge.target] = level[node] + 1;
                queue[tail++] = edge.target;
            }
        }
    }

    private void findPath() {
        int node = pathNodes[depth];
        if (node == sink) {
            amount = bottleneck[depth];
            applyIndex = depth - 1;
            stage = Stage.APPLY;
        } else if (currentArc[node] == adjacency[node].size()) {
            level[node] = -1;
            if (depth == 0) {
                index = 0;
                stage = Stage.LEVELS;
            } else {
                depth--;
                currentArc[pathNodes[depth]]++;
            }
        } else {
            int id = adjacency[node].getInt(currentArc[node]);
            var edge = edges.get(id);
            if (edge.remaining == 0 || level[edge.target] != level[node] + 1) {
                currentArc[node]++;
            } else {
                pathEdges[depth] = id;
                bottleneck[depth + 1] = Math.min(bottleneck[depth], edge.remaining);
                pathNodes[++depth] = edge.target;
            }
        }
    }

    private void applyPath() {
        if (applyIndex < 0) {
            depth = 0;
            bottleneck[0] = Long.MAX_VALUE;
            stage = Stage.PATH;
        } else {
            int id = pathEdges[applyIndex--];
            edges.get(id).remaining -= amount;
            edges.get(id ^ 1).remaining += amount;
        }
    }

    private void verifyComponent() {
        if (index == componentRows.size()) {
            row = 0;
            scan = 0;
            stage = Stage.COLLECT;
        } else {
            // Source edges follow component row order. Several paid rows may exceed
            // Long.MAX_VALUE in total, so completion uses individual demand edges.
            int id = adjacency[source].getInt(index++);
            if (edges.get(id).remaining != 0) {
                stage = Stage.FINISHED;
            }
        }
    }

    private void collectFlow() {
        if (row == componentRows.size()) {
            index = 0;
            stage = Stage.RELEASE;
            return;
        }
        int declaration = componentRows.getInt(row);
        if (scan == adjacency[declaration].size()) {
            row++;
            scan = 0;
        } else {
            int id = adjacency[declaration].getInt(scan++);
            int target = edges.get(id).target;
            if (target >= required.length && target < source) {
                long count = edges.get(id ^ 1).remaining;
                if (count > 0) {
                    groupFlow[declaration].put(target - required.length, count);
                }
            }
        }
    }

    private void releaseNode() {
        if (index < networkNodes.size()) {
            adjacency[networkNodes.getInt(index++)] = null;
        } else {
            edges = null;
            networkNodes = null;
            stage = Stage.COMPONENT;
        }
    }

    private void initializeImplicit() {
        if (index < implicitCapacity.length) {
            implicitCapacity[index] = capacity.getLong(index);
            index++;
        } else {
            implicit = new SparseItemCapacityAllocation(
                    implicitCapacity, required, (declaration, supply) -> matches.test(declaration, representatives.getInt(supply)));
            stage = Stage.IMPLICIT;
        }
    }

    private void finishImplicit() {
        if (!implicit.feasible()) {
            stage = Stage.FINISHED;
        } else {
            row = 0;
            implicitRowReady = false;
            amount = 0;
            stage = Stage.EXPAND;
        }
    }

    private void retarget() {
        if (index < flow.length) {
            if (required[index] < 0) {
                throw new IllegalArgumentException("Negative demand");
            }
            if (required[index] > 0) {
                positiveRows++;
                onlyRow = index;
            }
            // Previous results own their physical slices; release only this solver's
            // derived address map before expanding the next completed witness.
            flow[index++] = new Int2LongOpenHashMap();
        } else if (index - flow.length < available.length) {
            int supply = index++ - flow.length;
            physicalRemaining[supply] = available[supply];
        } else if (index - flow.length - available.length < representatives.size()) {
            int supply = index++ - flow.length - available.length;
            firstMember.set(supply, originalFirstMember.getInt(supply));
            capacity.set(supply, originalCapacity.getLong(supply));
        } else if (implicit != null) {
            implicit.retarget(required);
            stage = Stage.IMPLICIT;
        } else if (positiveRows <= 1 || representatives.size() <= 1) {
            // The same simple model needs no residual graph. Rebuild only its private
            // group witness; every newly visited eligibility still calls the matcher.
            index = 0;
            stage = Stage.RETARGET_SIMPLE_ROWS;
        } else {
            implicitCapacity = new long[representatives.size()];
            index = 0;
            stage = Stage.RETARGET_CAPACITY;
        }
    }

    private void retargetSimpleRow() {
        if (index < groupFlow.length) {
            groupFlow[index++] = new Int2LongOpenHashMap();
        } else if (positiveRows == 0) {
            feasible = true;
            stage = Stage.FINISHED;
        } else if (positiveRows == 1) {
            row = onlyRow;
            stage = Stage.SINGLE_ROW;
        } else if (representatives.isEmpty()) {
            stage = Stage.FINISHED;
        } else {
            stage = Stage.SINGLE_SUPPLY;
        }
    }

    private void retargetCapacity() {
        if (index < implicitCapacity.length) {
            implicitCapacity[index] = originalCapacity.getLong(index);
            index++;
        } else {
            // The initial Dinic/linear solve retains its positive group witness.
            // Import it once into the reusable forest; later probes keep that forest.
            implicit = new SparseItemCapacityAllocation(
                    implicitCapacity, required,
                    (declaration, supply) -> matches.test(declaration, representatives.getInt(supply)),
                    new SparseItemCapacityAllocation.Seed() {

                        private int declaration;
                        private ObjectIterator<Int2LongMap.Entry> entries;
                        private Int2LongMap.Entry entry;

                        @Override
                        public int firstAllocation(int declaration) {
                            this.declaration = declaration;
                            var values = groupFlow[declaration];
                            entries = values.int2LongEntrySet().fastIterator();
                            return nextAllocation(-1);
                        }

                        @Override
                        public int nextAllocation(int edge) {
                            if (!entries.hasNext()) {
                                groupFlow[declaration] = null;
                                entries = null;
                                entry = null;
                                return -1;
                            }
                            entry = entries.next();
                            return entry.getIntKey();
                        }

                        @Override
                        public int allocationSupply(int edge) {
                            return edge;
                        }

                        @Override
                        public long allocationAmount(int edge) {
                            return entry.getLongValue();
                        }
                    });
            stage = Stage.IMPLICIT;
        }
    }

    private void expand() {
        if (row == required.length) {
            feasible = true;
            stage = Stage.FINISHED;
        } else if (amount > 0) {
            int supply = firstMember.getInt(group);
            if (physicalRemaining[supply] == 0) {
                firstMember.set(group, nextMember[supply]);
            } else {
                long take = Math.min(amount, physicalRemaining[supply]);
                flow[row].addTo(supply, take);
                physicalRemaining[supply] -= take;
                amount -= take;
            }
        } else if (implicit != null) {
            if (!implicitRowReady) {
                implicitEdge = implicit.firstAllocation(row);
                implicitRowReady = true;
            } else if (implicitEdge == -1) {
                row++;
                implicitRowReady = false;
            } else {
                int edge = implicitEdge;
                implicitEdge = implicit.nextAllocation(edge);
                group = implicit.allocationSupply(edge);
                amount = implicit.allocationAmount(edge);
            }
        } else if (expansion == null) {
            expansion = groupFlow[row].int2LongEntrySet().fastIterator();
        } else if (expansion.hasNext()) {
            var entry = expansion.next();
            group = entry.getIntKey();
            amount = entry.getLongValue();
        } else {
            expansion = null;
            row++;
        }
    }
}
