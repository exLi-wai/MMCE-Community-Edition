package com.lw.modularmachine.machine.recipe.allocation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Detached, budgeted allocation of durable tool operations to physical item
 * stacks. A search branch is kept live until all rows are proved, so a locally
 * attractive stack choice cannot turn a later ordinary input into a false
 * negative.
 */
public final class ToolCapacityAllocation implements AutoCloseable {

    private static final long MAX_PROOF_STEPS = 1_000_000L;

    /**
     * Stable matching over detached inputs for this allocation's entire lifetime.
     */
    @FunctionalInterface
    public interface Matches {

        boolean test(int row, int supply);
    }

    public record Supply(int count, int maximumDamage, int damage) {

        public Supply {
            if (count < 1 || maximumDamage < 1 || damage < 0 || damage >= maximumDamage) {
                throw new IllegalArgumentException("Invalid durable tool supply");
            }
        }
    }

    public record Demand(long operations, int durability) {

        public Demand {
            if (operations < 0 || durability < 1) {
                throw new IllegalArgumentException("Invalid durable tool demand");
            }
        }
    }

    public record Operation(int row, int supply, long amount, int durability) {

        public Operation {
            if (row < 0 || supply < 0 || amount < 1 || durability < 1) {
                throw new IllegalArgumentException("Invalid durable tool operation");
            }
        }
    }

    private static final class Frame {

        private final int row;
        private final long remaining;
        private int nextSupply;
        private int candidateSupply = -1;
        private long nextAmount;
        private boolean advanced;
        private final int undoSupply;
        private int boundSupply;
        private long matchingCapacity;
        private boolean boundComplete;

        private Frame(int row, long remaining, int nextSupply, int undoSupply) {
            this.row = row;
            this.remaining = remaining;
            this.nextSupply = nextSupply;
            this.undoSupply = undoSupply;
            boundSupply = nextSupply;
        }
    }

    private enum Stage {
        INITIALIZE,
        ROOT_DEMANDS,
        ROOT_SUPPLIES,
        HALL_DEMANDS,
        HALL_SUPPLIES,
        HALL,
        SEARCH,
        FINISHED,
        INCONCLUSIVE
    }

    private final Supply[] supplies;
    private final Demand[] demands;
    private final Matches matches;
    private final long proofLimit;
    private final int[] counts;
    private final int[] damages;
    private final boolean[] firstTouched;
    private final ArrayDeque<Frame> stack = new ArrayDeque<>();
    private final List<Operation> operations = new ArrayList<>();
    private Stage stage = Stage.INITIALIZE;
    private boolean feasible;
    private int undoSupply = -1;
    private int undoOperation;
    private long proofSteps;
    private int initializedSupplies;
    private int rootDemand;
    private int rootSupply;
    private int minimumDurability = Integer.MAX_VALUE;
    private long totalDemand;
    private long totalCapacity;
    private int positiveDemands;
    private long[] relaxedDemands;
    private long[] relaxedSupplies;
    private int boundIndex;
    private ItemCapacityAllocation sharedCapacity;
    private boolean closed;

    @Override
    public void close() {
        closed = true;
        closeSharedCapacity();
        relaxedDemands = null;
        relaxedSupplies = null;
        stack.clear();
    }

    private void closeSharedCapacity() {
        if (sharedCapacity != null) {
            sharedCapacity.close();
            sharedCapacity = null;
        }
    }

    /**
     * Arrays are copied; callers may safely reuse their input after construction.
     */
    public ToolCapacityAllocation(Supply[] supplies, Demand[] demands, Matches matches) {
        this(supplies, demands, matches, MAX_PROOF_STEPS);
    }

    ToolCapacityAllocation(Supply[] supplies, Demand[] demands, Matches matches, long proofLimit) {
        if (supplies == null || demands == null || matches == null) {
            throw new NullPointerException("Tool allocation inputs must be non-null");
        }
        if (proofLimit < 1) {
            throw new IllegalArgumentException("Tool allocation proof limit must be positive");
        }
        this.supplies = supplies.clone();
        this.demands = demands.clone();
        this.matches = matches;
        this.proofLimit = proofLimit;
        counts = new int[supplies.length];
        damages = new int[supplies.length];
        firstTouched = new boolean[supplies.length];
        if (demands.length > 0) {
            stack.push(new Frame(0, demands[0].operations(), 0, -1));
            if (supplies.length == 0) {
                stage = Stage.ROOT_DEMANDS;
            }
        } else {
            feasible = true;
            stage = Stage.FINISHED;
        }
    }

    public boolean complete() {
        return stage == Stage.FINISHED || stage == Stage.INCONCLUSIVE;
    }

    public boolean feasible() {
        if (!complete()) {
            throw new IllegalStateException("Tool allocation is still in progress");
        }
        if (stage == Stage.INCONCLUSIVE) {
            throw new IllegalStateException("Tool allocation exhausted its bounded proof budget");
        }
        return feasible;
    }

    public boolean inconclusive() {
        return stage == Stage.INCONCLUSIVE;
    }

    public List<Operation> operations() {
        if (!complete() || !feasible) {
            throw new IllegalStateException("No complete tool allocation");
        }
        return List.copyOf(operations);
    }

    /** Internal cross-package access for recipe orchestration. */
    public int operationCount() {
        requireWitness();
        return operations.size();
    }

    /** Internal cross-package access for recipe orchestration. */
    public Operation operation(int index) {
        requireWitness();
        return operations.get(index);
    }

    private void requireWitness() {
        if (closed || !complete() || !feasible) {
            throw new IllegalStateException("No current complete tool allocation");
        }
    }

    /** Returns the minimum number of physical stack items touched in a supply. */
    public int reservedItems(int supply) {
        if (!complete() || !feasible) {
            throw new IllegalStateException("No complete tool allocation");
        }
        checkSupply(supply);
        if (demands.length == 0) {
            return 0;
        }
        int initial = supplies[supply].count();
        return initial - counts[supply] + (firstTouched[supply] ? 1 : 0);
    }

    public int remainingOrdinaryCapacity(int supply) {
        checkSupply(supply);
        return supplies[supply].count() - reservedItems(supply);
    }

    /**
     * Rejects the current witness and resumes the search for another assignment.
     */
    public void rejectSolution() {
        if (!complete() || !feasible) {
            throw new IllegalStateException("There is no feasible tool allocation to reject");
        }
        feasible = false;
        stage = Stage.SEARCH;
    }

    /**
     * Visits one bound entry, candidate branch, stack, or durability transition per
     * work unit.
     */
    public int advance(int budget) {
        if (closed) {
            throw new IllegalStateException("Tool capacity allocation is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative tool allocation budget");
        }
        int used = 0;
        while (!complete() && used < budget) {
            if (proofSteps == proofLimit) {
                stage = Stage.INCONCLUSIVE;
                closeSharedCapacity();
                relaxedDemands = null;
                relaxedSupplies = null;
                break;
            }
            if (stage == Stage.HALL) {
                int remaining = (int) Math.min(budget - used, proofLimit - proofSteps);
                int work = sharedCapacity.advance(remaining);
                used += work;
                proofSteps += work;
                if (sharedCapacity.complete()) {
                    if (sharedCapacity.feasible()) {
                        // This is only an optimistic operation-count proof. Ordered damage,
                        // touched items and ordinary sharing still use the exact search.
                        stage = Stage.SEARCH;
                    } else {
                        feasible = false;
                        stage = Stage.FINISHED;
                    }
                    closeSharedCapacity();
                }
                if (work == 0) {
                    break;
                }
                continue;
            }
            proofSteps++;
            used++;
            switch (stage) {
                case INITIALIZE -> initializeSupply();
                case ROOT_DEMANDS -> advanceRootDemand();
                case ROOT_SUPPLIES -> advanceRootSupply();
                case HALL_DEMANDS -> advanceHallDemand();
                case HALL_SUPPLIES -> advanceHallSupply();
                case HALL -> throw new IllegalStateException("Shared capacity must consume its remaining proof budget");
                case SEARCH -> advanceSearch();
                case FINISHED, INCONCLUSIVE -> throw new IllegalStateException("Completed tool allocation");
            }
        }
        return used;
    }

    private void initializeSupply() {
        resetSupply(initializedSupplies++);
        if (initializedSupplies == supplies.length) {
            stage = Stage.ROOT_DEMANDS;
        }
    }

    private void advanceRootDemand() {
        var demand = demands[rootDemand++];
        if (demand.operations() > 0) {
            positiveDemands++;
            minimumDurability = Math.min(minimumDurability, demand.durability());
            totalDemand = addCapped(totalDemand, demand.operations(), Long.MAX_VALUE);
        }
        if (rootDemand == demands.length) {
            stage = totalDemand == 0 ? Stage.SEARCH : Stage.ROOT_SUPPLIES;
        }
    }

    private void advanceRootSupply() {
        if (rootSupply < supplies.length) {
            // Even unmatched supplies and the cheapest durability contribute. This is
            // an optimistic total-operation bound, never an allocation witness.
            totalCapacity = addCapped(totalCapacity, capacity(rootSupply++, minimumDurability), totalDemand);
        }
        if (rootSupply == supplies.length || totalCapacity == totalDemand) {
            if (totalCapacity < totalDemand) {
                feasible = false;
                stage = Stage.FINISHED;
            } else if (positiveDemands > 1) {
                relaxedDemands = new long[demands.length];
                relaxedSupplies = new long[supplies.length];
                stage = Stage.HALL_DEMANDS;
            } else {
                stage = Stage.SEARCH;
            }
        }
    }

    private void advanceHallDemand() {
        if (boundIndex < demands.length) {
            relaxedDemands[boundIndex] = demands[boundIndex].operations();
            boundIndex++;
        } else {
            boundIndex = 0;
            stage = Stage.HALL_SUPPLIES;
        }
    }

    private void advanceHallSupply() {
        if (boundIndex < supplies.length) {
            // Each real operation costs at least the global minimum durability.
            // Uniform cheap operations overestimate every physical stack's capacity,
            // including an overshooting final break and subsequent fresh stack items.
            relaxedSupplies[boundIndex] = capacity(boundIndex, minimumDurability);
            boundIndex++;
        } else {
            sharedCapacity = new ItemCapacityAllocation(relaxedSupplies, relaxedDemands, matches::test);
            relaxedSupplies = null;
            relaxedDemands = null;
            stage = Stage.HALL;
        }
    }

    private void advanceSearch() {
        if (undoSupply >= 0) {
            advanceUndo();
            return;
        }
        if (stack.isEmpty()) {
            feasible = false;
            stage = Stage.FINISHED;
            return;
        }
        Frame frame = stack.peek();
        if (frame.remaining == 0) {
            if (frame.row + 1 == demands.length) {
                if (!frame.advanced) {
                    frame.advanced = true;
                    feasible = true;
                    stage = Stage.FINISHED;
                } else {
                    backtrack();
                }
                return;
            }
            if (!frame.advanced) {
                frame.advanced = true;
                stack.push(new Frame(frame.row + 1, demands[frame.row + 1].operations(), 0, -1));
                return;
            }
            backtrack();
            return;
        }
        if (!frame.boundComplete) {
            advanceRowBound(frame);
            return;
        }
        if (frame.candidateSupply < 0 || frame.nextAmount == 0) {
            if (frame.candidateSupply >= 0) {
                frame.candidateSupply = -1;
            }
            if (frame.nextSupply == supplies.length) {
                backtrack();
                return;
            }
            int candidateSupply = frame.nextSupply++;
            if (!matches.test(frame.row, candidateSupply)) {
                return;
            }
            frame.candidateSupply = candidateSupply;
            frame.nextAmount = Math.min(frame.remaining, capacity(frame.candidateSupply, demands[frame.row].durability()));
            if (frame.nextAmount == 0) {
                frame.candidateSupply = -1;
                return;
            }
        }
        long amount = frame.nextAmount--;
        int supply = frame.candidateSupply;
        apply(supply, amount, demands[frame.row].durability());
        operations.add(new Operation(frame.row, supply, amount, demands[frame.row].durability()));
        long remaining = frame.remaining - amount;
        stack.push(new Frame(frame.row, remaining, supply + 1, supply));
    }

    private void advanceRowBound(Frame frame) {
        if (frame.boundSupply < supplies.length) {
            int supply = frame.boundSupply++;
            if (matches.test(frame.row, supply)) {
                frame.matchingCapacity = addCapped(
                        frame.matchingCapacity,
                        capacity(supply, demands[frame.row].durability()),
                        frame.remaining);
            }
        }
        if (frame.matchingCapacity == frame.remaining) {
            frame.boundComplete = true;
        } else if (frame.boundSupply == supplies.length) {
            backtrack();
        }
    }

    private void backtrack() {
        Frame finished = stack.pop();
        if (finished.undoSupply >= 0) {
            operations.removeLast();
            resetSupply(finished.undoSupply);
            undoSupply = finished.undoSupply;
            undoOperation = 0;
        }
    }

    private long capacity(int supply, int durability) {
        if (counts[supply] == 0) {
            return 0;
        }
        return operationsUntilBreak(
                supplies[supply].maximumDamage(),
                damages[supply],
                durability) +
                (long) (counts[supply] - 1) * operationsUntilBreak(
                        supplies[supply].maximumDamage(),
                        0,
                        durability);
    }

    private void apply(int supply, long amount, int durability) {
        long first = operationsUntilBreak(supplies[supply].maximumDamage(), damages[supply], durability);
        long remaining = amount;
        if (remaining < first) {
            firstTouched[supply] = true;
            damages[supply] = Math.toIntExact(damages[supply] + remaining * durability);
            return;
        }
        remaining -= first;
        long perTool = operationsUntilBreak(supplies[supply].maximumDamage(), 0, durability);
        long broken = remaining / perTool;
        counts[supply] = Math.toIntExact(counts[supply] - 1L - broken);
        remaining %= perTool;
        firstTouched[supply] = remaining > 0;
        damages[supply] = remaining == 0 ? 0 : Math.toIntExact(remaining * durability);
    }

    private void resetSupply(int supply) {
        counts[supply] = supplies[supply].count();
        damages[supply] = supplies[supply].damage();
        firstTouched[supply] = false;
    }

    private void advanceUndo() {
        if (undoOperation == operations.size()) {
            undoSupply = -1;
            undoOperation = 0;
            return;
        }
        var operation = operations.get(undoOperation++);
        if (operation.supply() == undoSupply) {
            apply(undoSupply, operation.amount(), operation.durability());
        }
    }

    private void checkSupply(int supply) {
        if (supply < 0 || supply >= supplies.length) {
            throw new IndexOutOfBoundsException("Invalid tool supply index: " + supply);
        }
    }

    private static long operationsUntilBreak(int maximum, int damage, int durability) {
        return 1 + ((long) maximum - damage - 1) / durability;
    }

    private static long addCapped(long left, long right, long cap) {
        return left >= cap - right ? cap : left + right;
    }
}
