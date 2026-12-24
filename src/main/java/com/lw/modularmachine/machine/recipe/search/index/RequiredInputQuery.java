package com.lw.modularmachine.machine.recipe.search.index;

import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Binds an index to captured keys without losing the key type. */
public final class RequiredInputQuery<K> implements ResourceInputQuery {

    private final RequiredInputIndex<K> index;
    private final Set<K> available;
    private final Map<RecipeSearchCondition, List<K>> leafKeys;

    /** Binds an immutable catalog-owned leaf dictionary to this same captured key view. */
    public RequiredInputQuery<K> withLeafKeys(Map<RecipeSearchCondition, List<K>> keys) {
        return new RequiredInputQuery<>(index, available, false, keys);
    }

    @Override
    public LeafMatcher leafMatcher(RecipeSearchCondition condition) {
        var keys = leafKeys.get(condition);
        return keys == null ? null : observeLeaf(available, keys);
    }

    /** Every alternative lookup consumes one unit from the caller's existing budget. */
    public static <K> LeafMatcher observeLeaf(Set<K> available, List<K> keys) {
        return new LeafMatcher() {

            private int cursor;
            private boolean complete;
            private Presence presence = Presence.ABSENT;

            @Override
            public int advance(int budget) {
                if (budget < 0) {
                    throw new IllegalArgumentException("Negative condition-leaf budget");
                }
                int used = 0;
                while (!complete && used < budget) {
                    used++;
                    if (cursor == keys.size()) {
                        complete = true;
                    } else if (available.contains(keys.get(cursor++))) {
                        presence = Presence.PRESENT;
                        complete = true;
                    } else if (cursor == keys.size()) {
                        complete = true;
                    }
                }
                return used;
            }

            @Override
            public boolean complete() {
                return complete;
            }

            @Override
            public Presence presence() {
                if (!complete) {
                    throw new IllegalStateException("Condition leaf observation is still pending");
                }
                return presence;
            }
        };
    }

    public RequiredInputQuery(RequiredInputIndex<K> index, Set<K> available) {
        this(index, available, true);
    }

    /** Defensively freezes arbitrary map input. */
    public RequiredInputQuery(RequiredInputIndex<K> index, Map<K, ?> captured) {
        this(index, Map.copyOf(captured).keySet(), false);
    }

    /**
     * Retains a key view from an immutable captured resource snapshot without
     * copying every captured key.
     */
    public static <K> RequiredInputQuery<K> fromImmutableSnapshot(RequiredInputIndex<K> index, Map<K, ?> captured) {
        return new RequiredInputQuery<>(index, captured.keySet(), false);
    }

    private RequiredInputQuery(RequiredInputIndex<K> index, Set<K> available, boolean copy) {
        this(index, available, copy, Map.of());
    }

    private RequiredInputQuery(RequiredInputIndex<K> index, Set<K> available, boolean copy, Map<RecipeSearchCondition, List<K>> leafKeys) {
        this.index = Objects.requireNonNull(index, "index");
        this.available = copy ? Set.copyOf(available) : available;
        this.leafKeys = Objects.requireNonNull(leafKeys, "leafKeys");
    }

    @Override
    public boolean hasAnchors() {
        return index.hasAnchors();
    }

    @Override
    public int candidateCount() {
        return index.candidateCount(available);
    }

    @Override
    public BitSet select(Set<String> allowedIds) {
        var selected = index.select(available, allowedIds);
        retainMatches(selected);
        return selected;
    }

    @Override
    public void retainMatches(BitSet selected) {
        index.retainMatches(selected, available);
    }

    @Override
    public boolean matchesRank(int rank) {
        return index.matchesRequiredConditions(rank, available);
    }

    @Override
    public RankMatcher matcher(int rank) {
        var cursor = index.conditionMatcher(rank, available);
        return new RankMatcher() {

            @Override
            public int advance(int budget) {
                return cursor.advance(budget);
            }

            @Override
            public boolean complete() {
                return cursor.complete();
            }

            @Override
            public boolean matches() {
                return cursor.matches();
            }
        };
    }

    @Override
    public CandidateRanks candidateRanks(Set<String> allowedIds, int rankLimit) {
        var cursor = index.candidateRanks(available, allowedIds, rankLimit);
        return new CandidateRanks() {

            @Override
            public int advance(int budget) {
                return cursor.advance(budget);
            }

            @Override
            public boolean complete() {
                return cursor.complete();
            }

            @Override
            public int nextRank() {
                return cursor.nextRank();
            }
        };
    }
}
