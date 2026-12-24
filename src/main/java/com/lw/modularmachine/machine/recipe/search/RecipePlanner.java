package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.execution.RecipeOutputClaims;

import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.math.BigInteger;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Exact-key planner. Sessions hold only immutable snapshots and private
 * resumable scratch state.
 */
public final class RecipePlanner {

    private static final int DEFAULT_SEARCH_BUDGET = 65_536;

    private RecipePlanner() {}

    public enum Status {
        SELECTED,
        NO_MATCH,
        BUDGET_EXHAUSTED
    }

    public enum RejectionReason {
        INPUT,
        OUTPUT
    }

    public record SearchResult<K>(Status status, Optional<RecipePlan<K>> plan, int workUsed) {

        public SearchResult {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(plan, "plan");
            if ((status == Status.SELECTED) != plan.isPresent() || workUsed < 0) {
                throw new IllegalArgumentException("Invalid search result");
            }
        }
    }

    /**
     * Convenience entry point; runtime callers compile once and retain a Session
     * instead.
     */
    public static <K> Optional<RecipePlan<K>> select(ResourceSnapshot<K> snapshot, Collection<RecipeCandidate<K>> candidates) {
        var result = search(snapshot, candidates, DEFAULT_SEARCH_BUDGET);
        if (result.status() == Status.BUDGET_EXHAUSTED) {
            throw new IllegalStateException("Recipe planning budget exhausted; resume a Session");
        }
        return result.plan();
    }

    public static <K> SearchResult<K> search(ResourceSnapshot<K> snapshot, Collection<RecipeCandidate<K>> candidates, int workBudget) {
        return prepare(snapshot, new CompiledRecipeSet<>(candidates)).advance(workBudget);
    }

    public static <K> Session<K> prepare(ResourceSnapshot<K> snapshot, CompiledRecipeSet<K> recipes) {
        return prepare(snapshot, recipes, null);
    }

    static <K> Session<K> prepare(ResourceSnapshot<K> snapshot, CompiledRecipeSet<K> recipes, Set<String> allowedIds) {
        return prepareEntries(snapshot, recipes.entriesFor(snapshot, false, allowedIds));
    }

    static <K> Session<K> prepareEntries(ResourceSnapshot<K> snapshot, List<CompiledRecipeSet.Entry<K>> candidates) {
        return new Session<>(snapshot, List.copyOf(candidates), false);
    }

    public static <K> Session<K> prepareOutputs(ResourceSnapshot<K> snapshot, RecipeCandidate<K> paidOutput) {
        return new Session<>(snapshot, List.of(CompiledRecipeSet.paidOutputs(paidOutput)), true);
    }

    public static final class PaidOutputs<K> {

        private final List<CompiledRecipeSet.Entry<K>> entries;

        public PaidOutputs(String id, RecipeOutputClaims.FrozenRows<K> rows) {
            var candidate = RecipeCandidate.outputOnly(id, rows);
            entries = List.of(new CompiledRecipeSet.Entry<>(candidate, rows));
        }

        public Session<K> prepare(ResourceSnapshot<K> snapshot) {
            return new Session<>(snapshot, entries, true);
        }
    }

    /**
     * One owner at a time; advance never touches the world or re-sorts/restarts
     * candidates.
     */
    public static final class Session<K> {

        private enum Phase {
            NEXT,
            INPUT,
            EXISTING,
            EMPTY_CAPACITY,
            CAPACITY,
            EMPTY,
            COLLECT,
            OVERFLOW,
            MATERIALIZE
        }

        private final ResourceSnapshot<K> snapshot;
        private final List<CompiledRecipeSet.Entry<K>> candidates;
        private final boolean outputOnly;
        private final Int2ObjectMap<RecipePlan.Insertion<K>> insertions = new Int2ObjectLinkedOpenHashMap<>();
        private final Map<String, RejectionReason> rejections = new Object2ObjectOpenHashMap<>();
        private final IntArrayList emptySlots = new IntArrayList();
        private Phase phase = Phase.NEXT;
        private CompiledRecipeSet.Entry<K> current;
        private int candidateCursor, outputCursor, depth, missingTypes;
        private ObjectIterator<Object2LongMap.Entry<K>> inputEntries;
        private long[] remaining, amounts;
        private int[] next, chosen;
        private boolean[] triedPlacement;
        private Status terminal;
        private RecipePlan<K> selected;
        private long totalWork;
        private BigInteger emptyCapacity;
        private int emptySlot, emptyKey;
        private long maximumEmptyCapacity;
        private int capacityKey, capacitySlot;
        private long capacityCount;
        private int collectionCursor;
        private Iterator<RecipeCandidate.Output<K>> overflow;
        private RecipeCandidate.Output<K> overflowOutput;
        private int overflowSlot;
        private long overflowRemaining;
        private Set<K> discardedOverflow = Set.of();
        private Iterator<RecipePlan.Insertion<K>> materialization;
        private ObjectArrayList<RecipePlan.Insertion<K>> completedInsertions;

        public Set<K> discardedOverflow() {
            return Set.copyOf(discardedOverflow);
        }

        private Session(ResourceSnapshot<K> snapshot, List<CompiledRecipeSet.Entry<K>> candidates, boolean outputOnly) {
            this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
            this.outputOnly = outputOnly;
            this.candidates = candidates;
            if (candidates.isEmpty()) {
                terminal = Status.NO_MATCH;
            }
        }

        public long totalWork() {
            return totalWork;
        }

        public Map<String, RejectionReason> rejections() {
            return Map.copyOf(rejections);
        }

        /**
         * Continue in the same priority order when another resource rejects this
         * candidate.
         */
        void rejectSelected() {
            if (terminal != Status.SELECTED || outputOnly) {
                throw new IllegalStateException("No start candidate to reject");
            }
            selected = null;
            terminal = null;
            phase = Phase.NEXT;
        }

        public SearchResult<K> advance(int workBudget) {
            if (workBudget < 0) {
                throw new IllegalArgumentException("Negative planning budget");
            }
            int used = 0;
            while (terminal == null && used < workBudget) {
                used++;
                totalWork++;
                switch (phase) {
                    case NEXT -> nextCandidate();
                    case INPUT -> checkInput();
                    case EXISTING -> fillExisting();
                    case EMPTY_CAPACITY -> checkEmptyCapacity();
                    case CAPACITY -> checkCapacity();
                    case EMPTY -> assignEmpty();
                    case COLLECT -> collectInsertions();
                    case OVERFLOW -> placeOverflow();
                    case MATERIALIZE -> materializePlan();
                }
            }
            return new SearchResult<>(
                    terminal == null ? Status.BUDGET_EXHAUSTED : terminal,
                    Optional.ofNullable(selected),
                    used);
        }

        private void nextCandidate() {
            if (candidateCursor == candidates.size()) {
                terminal = Status.NO_MATCH;
                return;
            }
            current = candidates.get(candidateCursor++);
            if (!outputOnly && current.anchorKey != null && snapshot.inputCount(current.anchorKey) < current.anchorAmount) {
                rejections.put(current.recipe.id(), RejectionReason.INPUT);
                phase = Phase.NEXT;
                return;
            }
            remaining = current.outputAmounts();
            missingTypes = remaining.length;
            inputEntries = Object2LongMaps.fastIterator(current.input);
            outputCursor = depth = 0;
            insertions.clear();
            discardedOverflow = Set.of();
            emptySlots.clear();
            emptyCapacity = BigInteger.ZERO;
            phase = outputOnly ? Phase.EXISTING : Phase.INPUT;
        }

        private void checkInput() {
            if (!inputEntries.hasNext()) {
                phase = Phase.EXISTING;
                return;
            }
            var entry = inputEntries.next();
            if (snapshot.inputCount(entry.getKey()) < entry.getLongValue()) {
                rejections.put(current.recipe.id(), RejectionReason.INPUT);
                phase = Phase.NEXT;
            }
        }

        private void fillExisting() {
            if (outputCursor == snapshot.outputs().size()) {
                BigInteger needed = BigInteger.ZERO;
                for (long amount : remaining) {
                    needed = needed.add(BigInteger.valueOf(amount));
                }
                if (missingTypes > emptySlots.size() || needed.compareTo(emptyCapacity) > 0) {
                    rejections.put(current.recipe.id(), RejectionReason.OUTPUT);
                    phase = Phase.NEXT;
                    return;
                }
                capacityKey = capacitySlot = 0;
                capacityCount = 0;
                phase = Phase.CAPACITY;
                return;
            }
            int slotIndex = outputCursor++;
            var slot = snapshot.outputs().get(slotIndex);
            if (slot.key() == null) {
                if (slot.capacity() > 0) {
                    emptySlot = slotIndex;
                    emptyKey = 0;
                    maximumEmptyCapacity = 0;
                    phase = Phase.EMPTY_CAPACITY;
                }
                return;
            }
            int key = current.outputIndices.getInt(slot.key());
            if (key < 0 || remaining[key] == 0) {
                return;
            }
            long amount = Math.min(remaining[key], Math.max(0, slot.capacityFor(slot.key()) - slot.count()));
            if (amount == 0) {
                return;
            }
            remaining[key] -= amount;
            if (remaining[key] == 0) {
                missingTypes--;
            }
            insertions.put(slotIndex, new RecipePlan.Insertion<>(slotIndex, slot.key(), amount));
            if (missingTypes == 0) {
                finish();
            }
        }

        private void checkEmptyCapacity() {
            if (emptyKey < current.outputKeys.size()) {
                var slot = snapshot.outputs().get(emptySlot);
                maximumEmptyCapacity = Math.max(maximumEmptyCapacity, slot.capacityFor(current.outputKeys.get(emptyKey++)));
                return;
            }
            if (maximumEmptyCapacity > 0) {
                emptySlots.add(emptySlot);
                emptyCapacity = emptyCapacity.add(BigInteger.valueOf(maximumEmptyCapacity));
            }
            phase = Phase.EXISTING;
        }

        private void checkCapacity() {
            if (capacityKey == remaining.length) {
                next = new int[emptySlots.size()];
                chosen = new int[emptySlots.size()];
                amounts = new long[emptySlots.size()];
                triedPlacement = new boolean[emptySlots.size()];
                phase = Phase.EMPTY;
                return;
            }
            long needed = remaining[capacityKey];
            if (needed == 0 || capacityCount >= needed) {
                capacityKey++;
                capacitySlot = 0;
                capacityCount = 0;
                return;
            }
            if (capacitySlot == emptySlots.size()) {
                rejections.put(current.recipe.id(), RejectionReason.OUTPUT);
                phase = Phase.NEXT;
                return;
            }
            long available = snapshot.outputs().get(emptySlots.getInt(capacitySlot++))
                    .capacityFor(current.outputKeys.get(capacityKey));
            capacityCount += Math.min(available, needed - capacityCount);
        }

        private void assignEmpty() {
            if (missingTypes == 0) {
                finish();
                return;
            }
            // Each remaining kind needs its own slot, even if total capacity is enough.
            if (missingTypes > emptySlots.size() - depth) {
                backtrack();
                return;
            }
            int key = next[depth]++;
            if (key < remaining.length) {
                if (remaining[key] == 0) {
                    return;
                }
                long amount = Math.min(
                        remaining[key],
                        snapshot.outputs().get(emptySlots.getInt(depth)).capacityFor(current.outputKeys.get(key)));
                if (amount == 0) {
                    return;
                }
                triedPlacement[depth] = true;
                chosen[depth] = key;
                amounts[depth] = amount;
                remaining[key] -= amount;
                if (remaining[key] == 0) {
                    missingTypes--;
                }
                descend();
            } else {
                if (key == remaining.length && !triedPlacement[depth]) {
                    // Some slots reject all remaining keys. Skipping must be an explicit branch.
                    chosen[depth] = -1;
                    amounts[depth] = 0;
                    descend();
                } else {
                    // A solution that leaves this slot empty could move a compatible output
                    // here from a later slot. Once all placements failed, skipping cannot help.
                    backtrack();
                }
            }
        }

        private void descend() {
            depth++;
            if (depth < next.length) {
                next[depth] = 0;
                triedPlacement[depth] = false;
            }
        }

        private void backtrack() {
            if (depth == 0) {
                rejections.put(current.recipe.id(), RejectionReason.OUTPUT);
                phase = Phase.NEXT;
                return;
            }
            depth--;
            int key = chosen[depth];
            if (key >= 0) {
                if (remaining[key] == 0) {
                    missingTypes++;
                }
                remaining[key] += amounts[depth];
            }
        }

        private void finish() {
            collectionCursor = 0;
            phase = Phase.COLLECT;
        }

        private void collectInsertions() {
            if (collectionCursor < depth) {
                int i = collectionCursor++;
                if (chosen[i] >= 0) {
                    insertions.put(
                            emptySlots.getInt(i),
                            new RecipePlan.Insertion<>(emptySlots.getInt(i), current.outputKeys.get(chosen[i]), amounts[i]));
                }
                return;
            }
            overflow = current.overflowOutputs.iterator();
            nextOverflow();
            phase = Phase.OVERFLOW;
        }

        private void nextOverflow() {
            overflowSlot = 0;
            overflowOutput = overflow.hasNext() ? overflow.next() : null;
            overflowRemaining = overflowOutput == null ? 0 : overflowOutput.count();
        }

        /**
         * Required outputs own their space first; explicit overflow rows use the
         * remainder.
         */
        private void placeOverflow() {
            if (overflowOutput == null) {
                materialization = insertions.values().iterator();
                completedInsertions = new ObjectArrayList<>(insertions.size());
                phase = Phase.MATERIALIZE;
                return;
            }
            if (overflowRemaining == 0 || overflowSlot == snapshot.outputs().size()) {
                if (overflowRemaining > 0) {
                    if (discardedOverflow.isEmpty()) {
                        discardedOverflow = new HashSet<>();
                    }
                    discardedOverflow.add(overflowOutput.key());
                }
                nextOverflow();
                return;
            }
            var output = overflowOutput;
            int index = overflowSlot++;
            var slot = snapshot.outputs().get(index);
            var prior = insertions.get(index);
            K storedKey = prior == null ? slot.key() : prior.key();
            if (storedKey != null && !storedKey.equals(output.key())) {
                return;
            }
            long count = Math.addExact(slot.count(), prior == null ? 0 : prior.count());
            long amount = Math.min(overflowRemaining, Math.max(0, slot.capacityFor(output.key()) - count));
            if (amount > 0) {
                insertions.put(
                        index,
                        new RecipePlan.Insertion<>(index, output.key(), Math.addExact(amount, prior == null ? 0 : prior.count())));
                overflowRemaining -= amount;
            }
        }

        private void materializePlan() {
            if (materialization.hasNext()) {
                completedInsertions.add(materialization.next());
                return;
            }
            // Compiled inputs are immutable and validated once by the catalog. Each
            // insertion was validated when placed; the completed list now belongs to
            // the result and must not be cleared when the session rejects it later.
            selected = RecipePlan.takeOwnership(
                    snapshot.revision(),
                    current.recipe,
                    outputOnly ? Map.of() : current.input,
                    completedInsertions);
            materialization = null;
            completedInsertions = null;
            terminal = Status.SELECTED;
        }
    }
}
