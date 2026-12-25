package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

import java.util.BitSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Internal per-group startup exclusions. A rejected rank watches one sufficient
 * failure. Eligible ranks remain candidates for every subsequent search, even
 * when a previous physical allocation, output layout or callback rejected them.
 * Only a completed update can be handed to another search.
 */
final class RecipeSearchFailureLedger {

    private final Map<ItemResourceKey, Long> inputs;
    private final BitSet satisfied;
    private final BitSet eligible;
    // Intrusive lists of blocked ranks. Zero is the end marker, ranks are stored
    // as rank + 1. Only a restored condition needs to visit its own list.
    private final Links firstBlocked;
    private final Links nextBlocked;

    /**
     * Updates copy only touched 128-entry pages. A published ledger is never edited
     * again.
     */
    private static final class Links {

        private static final int SHIFT = 7;
        private static final int PAGE = 1 << SHIFT;
        private final int[][] pages;
        private final BitSet privatePages = new BitSet();

        Links(int length) {
            pages = new int[(length + PAGE - 1) >>> SHIFT][];
        }

        Links(Links previous) {
            pages = previous.pages.clone();
        }

        int get(int index) {
            var page = pages[index >>> SHIFT];
            return page == null ? 0 : page[index & (PAGE - 1)];
        }

        void set(int index, int value) {
            int number = index >>> SHIFT;
            if (!privatePages.get(number)) {
                var old = pages[number];
                pages[number] = old == null ? new int[PAGE] : old.clone();
                privatePages.set(number);
            }
            pages[number][index & (PAGE - 1)] = value;
        }

        long maximumBytes() {
            return (long) pages.length * (PAGE * Integer.BYTES + Long.BYTES);
        }
    }

    long maximumBytes() {
        return firstBlocked.maximumBytes() + nextBlocked.maximumBytes() + ((long) eligible.size() + satisfied.size()) / 8;
    }

    /** Catalog-owned initial state for an empty inventory. */
    RecipeSearchFailureLedger(int[][] conditions, int thresholdCount) {
        inputs = Map.of();
        satisfied = new BitSet();
        eligible = new BitSet(conditions.length);
        firstBlocked = new Links(thresholdCount);
        nextBlocked = new Links(conditions.length);
        for (int rank = 0; rank < conditions.length; rank++) {
            if (conditions[rank].length == 0) {
                eligible.set(rank);
            } else {
                block(rank, conditions[rank][0]);
            }
        }
    }

    private RecipeSearchFailureLedger(RecipeSearchFailureLedger previous, Map<ItemResourceKey, Long> inputs) {
        this.inputs = inputs;
        satisfied = (BitSet) previous.satisfied.clone();
        eligible = (BitSet) previous.eligible.clone();
        firstBlocked = new Links(previous.firstBlocked);
        nextBlocked = new Links(previous.nextBlocked);
    }

    private void block(int rank, int condition) {
        eligible.clear(rank);
        nextBlocked.set(rank, firstBlocked.get(condition));
        firstBlocked.set(condition, rank + 1);
    }

    BitSet candidates() {
        return (BitSet) eligible.clone();
    }

    boolean excludesAll(BitSet allowed) {
        return allowed == null ? eligible.isEmpty() : !eligible.intersects(allowed);
    }

    /**
     * Only for disjoint, exact input keys with scaled quantities. Preserve the
     * original batch when a gain cannot raise the tightest input limit. Treat
     * losses separately, using the selected plan's fresh payment proof.
     */
    boolean canIncreaseParallel(Object2LongMap<ItemResourceKey> demand, Object2LongMap<ItemResourceKey> gains, int ceiling) {
        int before = ceiling;
        int after = ceiling;
        for (var row : demand.object2LongEntrySet()) {
            var key = row.getKey();
            long amount = row.getLongValue();
            long captured = inputs.getOrDefault(key, 0L);
            long gain = gains.getLong(key);
            long increased = captured + Math.min(gain, Long.MAX_VALUE - captured);
            before = (int) Math.min(before, captured / amount);
            after = (int) Math.min(after, increased / amount);
        }

        return after > before;
    }

    // Commit-time check only. Never walk a whole posting or update the ledger
    // here. A restored watch returns control to the budgeted search instead.
    boolean restoresWatch(StartupItemIndex index, ItemResourceKey key, long gain, int limit) {
        var thresholds = index.thresholds(key);
        long before = inputs.getOrDefault(key, 0L);
        int start = StartupItemIndex.upperBound(thresholds, before);
        int end = StartupItemIndex.upperBound(thresholds, Math.addExact(before, gain));
        for (int i = start; i < end; i++) {
            var threshold = thresholds.get(i);
            if (firstBlocked.get(threshold.id) != 0 && threshold.neededBefore(limit)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Uses immutable full group snapshots. No intermediate hatch delta is visible.
     */
    static final class Update {

        private final StartupItemIndex index;
        private final RecipeSearchFailureLedger previous;
        private RecipeSearchFailureLedger next;
        private final Map<ItemResourceKey, Long> inputs;
        private final Iterator<ItemResourceKey> oldKeys;
        private final Iterator<ItemResourceKey> newKeys;
        private final BitSet dirty = new BitSet();
        private final BitSet lost = new BitSet();
        private IntIterator losing;
        private List<StartupItemIndex.Threshold> thresholds = List.of();
        private int cursor;
        private int end;
        private int waking;
        private boolean increasing;
        private int rank = -1;
        private int condition;
        private boolean checking;
        private boolean complete;

        Update(StartupItemIndex index, RecipeSearchFailureLedger previous, Map<ItemResourceKey, Long> inputs, Set<ItemResourceKey> changedKeys) {
            this.index = index;
            this.previous = previous;
            complete = changedKeys != null && changedKeys.isEmpty();
            this.inputs = inputs;
            next = previous;
            oldKeys = changedKeys == null ? previous.inputs.keySet().iterator() : changedKeys.iterator();
            newKeys = changedKeys == null ? inputs.keySet().iterator() : Collections.emptyIterator();
        }

        int advance(int budget) {
            int used = 0;
            while (!complete && used < budget) {
                used++;
                if (checking) {
                    checkRank();
                } else if (waking != 0) {
                    dirty.set(waking - 1);
                    waking = next.nextBlocked.get(waking - 1);
                } else if (losing != null && losing.hasNext()) {
                    lost.set(losing.nextInt());
                } else if (cursor < end) {
                    var threshold = thresholds.get(cursor++);
                    next.satisfied.set(threshold.id, increasing);
                    if (increasing) {
                        waking = next.firstBlocked.get(threshold.id);
                        next.firstBlocked.set(threshold.id, 0);
                    } else {
                        losing = threshold.ranks();
                    }
                } else if (oldKeys.hasNext()) {
                    var key = oldKeys.next();
                    change(key, previous.inputs.getOrDefault(key, 0L), inputs.getOrDefault(key, 0L));
                } else if (newKeys.hasNext()) {
                    var key = newKeys.next();
                    if (!previous.inputs.containsKey(key)) {
                        change(key, 0L, inputs.get(key));
                    }
                } else {
                    // Apply all changes before reassigning any watch. A rank losing one
                    // condition and gaining another in this batch is checked exactly once.
                    lost.and(previous.eligible);
                    dirty.or(lost);
                    checking = true;
                    nextRank();
                }
            }
            return used;
        }

        private void change(ItemResourceKey key, long before, long now) {
            if (before == now) {
                return;
            }
            if (next == previous) {
                next = new RecipeSearchFailureLedger(previous, inputs);
            }
            thresholds = index.thresholds(key);
            increasing = now > before;
            cursor = StartupItemIndex.upperBound(thresholds, Math.min(before, now));
            end = StartupItemIndex.upperBound(thresholds, Math.max(before, now));
        }

        private void checkRank() {
            var required = index.conditions(rank);
            int id = required[condition++];
            if (!next.satisfied.get(id)) {
                next.block(rank, id);
                nextRank();
            } else if (condition == required.length) {
                next.eligible.set(rank);
                nextRank();
            }
        }

        private void nextRank() {
            condition = 0;
            rank = dirty.nextSetBit(rank + 1);
            complete = rank < 0;
        }

        RecipeSearchFailureLedger result() {
            return complete ? next : null;
        }
    }
}
