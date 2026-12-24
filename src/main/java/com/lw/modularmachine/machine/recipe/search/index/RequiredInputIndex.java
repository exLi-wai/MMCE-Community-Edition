package com.lw.modularmachine.machine.recipe.search.index;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Immutable necessary-input anchors shared by resource-specific adapters and
 * the generic planner. Keys must be immutable, and every supplied key must be
 * required for its recipe. No quantities, resource access or production
 * authority live here.
 */
public final class RequiredInputIndex<K> {

    private final List<Anchor<K>> anchors;
    private final List<List<Set<K>>> conditions;
    private final boolean matchAllConditions;
    private final Object2IntMap<String> ranksById;
    private final Object2ObjectMap<K, IntList> ranksByAnchor;
    private final IntList ranksWithoutAnchor;

    /**
     * The list order must be the owning catalog's priority/ID order. Resource
     * indexes combined in one query must use that same catalog and rank space.
     */
    public RequiredInputIndex(List<RecipeInputs<K>> recipes) {
        this(recipes.stream()
                .map(recipe -> new RecipeInputGroups<>(recipe.recipeId(), recipe.keys().stream().map(List::of).toList()))
                .toList(), false);
    }

    /**
     * Builds a grouped index where every outer condition is required and its keys
     * are alternatives.
     */
    public static <K> RequiredInputIndex<K> grouped(List<RecipeInputGroups<K>> recipes) {
        return new RequiredInputIndex<>(recipes, true);
    }

    private RequiredInputIndex(List<RecipeInputGroups<K>> recipes, boolean matchAllConditions) {
        this.matchAllConditions = matchAllConditions;
        var frequency = new Object2IntOpenHashMap<K>();
        frequency.defaultReturnValue(0);
        for (var recipe : recipes) {
            var distinct = new ObjectOpenHashSet<K>();
            for (var condition : recipe.conditions()) {
                distinct.addAll(condition);
            }
            for (var key : distinct) {
                frequency.addTo(key, 1);
            }
        }
        var compiled = new ArrayList<Anchor<K>>(recipes.size());
        var compiledConditions = new ArrayList<List<Set<K>>>(recipes.size());
        var ids = new Object2IntOpenHashMap<String>();
        ids.defaultReturnValue(-1);
        var anchored = new Object2ObjectOpenHashMap<K, IntArrayList>();
        var unanchored = new IntArrayList();
        for (var recipe : recipes) {
            int rank = compiled.size();
            if (ids.put(recipe.recipeId(), rank) != -1) {
                throw new IllegalArgumentException("Duplicate recipe ID: " + recipe.recipeId());
            }
            var declaredConditions = recipe.conditions().stream().map(Set::copyOf).filter(condition -> !condition.isEmpty())
                    .toList();
            Set<K> anchor = null;
            long anchorCost = Long.MAX_VALUE;
            if (matchAllConditions) {
                for (var condition : declaredConditions) {
                    long cost = 0;
                    for (var key : condition) {
                        cost += frequency.getInt(key);
                    }
                    if (anchor == null || cost < anchorCost) {
                        anchor = condition;
                        anchorCost = cost;
                    }
                }
                compiledConditions.add(declaredConditions);
            } else {
                K selected = null;
                for (var condition : declaredConditions) {
                    for (var key : condition) {
                        if (selected == null || frequency.getInt(key) < frequency.getInt(selected)) {
                            selected = key;
                        }
                    }
                }
                anchor = selected == null ? null : Set.of(selected);
                compiledConditions.add(anchor == null ? List.of() : List.of(anchor));
            }
            compiled.add(new Anchor<>(recipe.recipeId(), anchor));
            if (anchor == null) {
                unanchored.add(rank);
            } else {
                for (var key : anchor) {
                    anchored.computeIfAbsent(key, ignored -> new IntArrayList()).add(rank);
                }
            }
        }
        var frozen = new Object2ObjectOpenHashMap<K, IntList>(anchored.size());
        anchored.object2ObjectEntrySet().forEach(entry -> {
            entry.getValue().trim();
            frozen.put(entry.getKey(), IntLists.unmodifiable(entry.getValue()));
        });
        unanchored.trim();
        anchors = List.copyOf(compiled);
        conditions = List.copyOf(compiledConditions);
        ranksById = Object2IntMaps.unmodifiable(ids);
        ranksByAnchor = Object2ObjectMaps.unmodifiable(frozen);
        ranksWithoutAnchor = IntLists.unmodifiable(unanchored);
    }

    public boolean hasAnchors() {
        return !ranksByAnchor.isEmpty();
    }

    /** Returns the owning catalog rank, or -1 when the ID is absent. */
    public int rankOf(String recipeId) {
        return ranksById.getInt(recipeId);
    }

    /**
     * Null means this resource cannot exclude the recipe by an input anchor. OR
     * anchors have no single key.
     */
    public @Nullable K anchorKey(int rank) {
        var keys = anchors.get(rank).keys();
        if (keys == null) {
            return null;
        }
        if (keys.size() != 1) {
            throw new IllegalStateException("An OR anchor does not have a single necessary key");
        }
        return keys.iterator().next();
    }

    public boolean matchesRequiredConditions(int rank, Set<K> available) {
        return conditions.get(rank).stream().allMatch(condition -> condition.stream().anyMatch(available::contains));
    }

    public RankConditionMatcher conditionMatcher(int rank, Set<K> available) {
        return new RankConditionMatcher(conditions.get(rank), available);
    }

    public static final class RankConditionMatcher<K> {

        private final List<Set<K>> conditions;
        private final Set<K> available;
        private int conditionIndex;
        private Iterator<K> alternatives;
        private boolean complete;
        private boolean matches;

        private RankConditionMatcher(List<Set<K>> conditions, Set<K> available) {
            this.conditions = conditions;
            this.available = available;
            if (conditions.isEmpty()) {
                complete = true;
                matches = true;
            } else {
                alternatives = conditions.getFirst().iterator();
            }
        }

        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative grouped-condition budget");
            }
            int used = 0;
            while (!complete && used < budget) {
                if (!alternatives.hasNext()) {
                    complete = true;
                    matches = false;
                    break;
                }
                boolean present = available.contains(alternatives.next());
                used++;
                if (present) {
                    if (++conditionIndex == conditions.size()) {
                        complete = true;
                        matches = true;
                    } else {
                        alternatives = conditions.get(conditionIndex).iterator();
                    }
                }
            }
            return used;
        }

        public boolean complete() {
            return complete;
        }

        public boolean matches() {
            if (!complete) {
                throw new IllegalStateException("Grouped condition query is still pending");
            }
            return matches;
        }
    }

    /**
     * Creates a budgeted candidate-union cursor over immutable postings. The
     * captured available-key and allowed-ID sets must remain stable for the cursor
     * lifetime; search sessions pass immutable owner snapshots.
     */
    public CandidateRanks candidateRanks(Set<K> available, Set<String> allowedIds, int rankLimit) {
        return new CandidateRanks(available, allowedIds, rankLimit);
    }

    public final class CandidateRanks {

        private final Set<String> allowedIds;
        private final int rankLimit;
        private final Iterator<K> availableKeys;
        private final BitSet selected = new BitSet();
        private IntList posting = IntLists.EMPTY_LIST;
        private int postingCursor;
        private int unanchoredCursor;
        private int resultCursor;
        private boolean readingUnanchored;
        private boolean complete;

        private CandidateRanks(Set<K> available, Set<String> allowedIds, int rankLimit) {
            this.allowedIds = allowedIds;
            this.rankLimit = Math.min(Math.max(rankLimit, 0), anchors.size());
            availableKeys = available.iterator();
            complete = this.rankLimit == 0;
        }

        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative posting-query budget");
            }
            int used = 0;
            while (!complete && used < budget) {
                if (!readingUnanchored) {
                    if (postingCursor < posting.size()) {
                        add(posting.getInt(postingCursor++));
                        used++;
                    } else if (availableKeys.hasNext()) {
                        posting = ranksByAnchor.get(availableKeys.next());
                        if (posting == null) {
                            posting = IntLists.EMPTY_LIST;
                        }
                        postingCursor = 0;
                        used++;
                    } else {
                        readingUnanchored = true;
                    }
                } else if (unanchoredCursor < ranksWithoutAnchor.size()) {
                    add(ranksWithoutAnchor.getInt(unanchoredCursor++));
                    used++;
                } else {
                    complete = true;
                }
            }
            if (!complete && readingUnanchored && unanchoredCursor == ranksWithoutAnchor.size()) {
                complete = true;
            }
            return used;
        }

        private void add(int rank) {
            if (rank >= rankLimit) {
                return;
            }
            var anchor = anchors.get(rank);
            var id = anchor.recipeId();
            if (allowedIds == null || allowedIds.contains(id)) {
                selected.set(rank);
            }
        }

        public boolean complete() {
            return complete;
        }

        public int nextRank() {
            if (!complete) {
                throw new IllegalStateException("Posting query is still pending");
            }
            int next = selected.nextSetBit(resultCursor);
            if (next >= 0) {
                resultCursor = next + 1;
            }
            return next;
        }
    }

    public int candidateCount(Set<K> available) {
        return countMatches(available, Integer.MAX_VALUE);
    }

    /**
     * Returns a new query-owned bitmap. Null allowedIds means all catalog recipes;
     * an empty set means none. Key presence is only a necessary condition.
     */
    public BitSet select(Set<K> available, Set<String> allowedIds) {
        var selected = new BitSet(anchors.size());
        if (allowedIds != null && preferIdLookup(available, allowedIds.size())) {
            for (var id : allowedIds) {
                var rank = ranksById.getInt(id);
                if (rank >= 0 && matches(rank, available)) {
                    selected.set(rank);
                }
            }
            return selected;
        }
        include(selected, ranksWithoutAnchor, allowedIds);
        if (available.size() > ranksByAnchor.size()) {
            for (var posting : ranksByAnchor.object2ObjectEntrySet()) {
                if (available.contains(posting.getKey())) {
                    include(selected, posting.getValue(), allowedIds);
                }
            }
        } else {
            for (var key : available) {
                var posting = ranksByAnchor.get(key);
                if (posting != null) {
                    include(selected, posting, allowedIds);
                }
            }
        }
        return selected;
    }

    private void include(BitSet selected, IntList ranks, Set<String> allowedIds) {
        for (int index = 0; index < ranks.size(); index++) {
            int rank = ranks.getInt(index);
            var anchor = anchors.get(rank);
            if (allowedIds == null || allowedIds.contains(anchor.recipeId())) {
                selected.set(rank);
            }
        }
    }

    /**
     * Intersects a query-owned bitmap from the same catalog with this resource's
     * necessary condition. No-input recipes pass; stored index data never changes.
     */
    public void retainMatches(BitSet selected, Set<K> available) {
        if (!hasAnchors()) {
            return;
        }
        for (int rank = selected.nextSetBit(0); rank >= 0; rank = selected.nextSetBit(rank + 1)) {
            if (!matches(rank, available)) {
                selected.clear(rank);
            }
        }
    }

    private boolean matches(int rank, Set<K> available) {
        if (matchAllConditions) {
            return matchesRequiredConditions(rank, available);
        }
        var anchor = anchors.get(rank).keys();
        return anchor == null || anchor.stream().anyMatch(available::contains);
    }

    private boolean preferIdLookup(Set<K> available, int allowedCount) {
        if (allowedCount <= 1 || allowedCount <= ranksWithoutAnchor.size() + Math.min(available.size(), ranksByAnchor.size())) {
            return true;
        }
        return countMatches(available, allowedCount) >= allowedCount;
    }

    private int countMatches(Set<K> available, int stopAt) {
        if (!matchAllConditions) {
            int count = ranksWithoutAnchor.size();
            if (available.size() > ranksByAnchor.size()) {
                for (var posting : ranksByAnchor.object2ObjectEntrySet()) {
                    if (available.contains(posting.getKey())) {
                        count += posting.getValue().size();
                        if (count >= stopAt) {
                            return count;
                        }
                    }
                }
            } else {
                for (var key : available) {
                    var posting = ranksByAnchor.get(key);
                    if (posting != null) {
                        count += posting.size();
                        if (count >= stopAt) {
                            return count;
                        }
                    }
                }
            }
            return count;
        }
        var matched = new BitSet(anchors.size());
        for (int index = 0; index < ranksWithoutAnchor.size(); index++) {
            matched.set(ranksWithoutAnchor.getInt(index));
        }
        if (available.size() > ranksByAnchor.size()) {
            for (var posting : ranksByAnchor.object2ObjectEntrySet()) {
                if (available.contains(posting.getKey())) {
                    posting.getValue().forEach((int rank) -> matched.set(rank));
                    if (matched.cardinality() >= stopAt) {
                        return matched.cardinality();
                    }
                }
            }
        } else {
            for (var key : available) {
                var posting = ranksByAnchor.get(key);
                if (posting != null) {
                    posting.forEach((int rank) -> matched.set(rank));
                    if (matched.cardinality() >= stopAt) {
                        return matched.cardinality();
                    }
                }
            }
        }
        return matched.cardinality();
    }

    /** Distinct required keys retain declaration order for equal-frequency ties. */
    public record RecipeInputs<K>(String recipeId, List<K> keys) {

        public RecipeInputs {
            if (recipeId == null || recipeId.isBlank()) {
                throw new IllegalArgumentException("Recipe id is required");
            }
            keys = List.copyOf(new ObjectLinkedOpenHashSet<>(keys));
        }
    }

    public record RecipeInputGroups<K>(String recipeId, List<List<K>> conditions) {

        public RecipeInputGroups {
            if (recipeId == null || recipeId.isBlank()) {
                throw new IllegalArgumentException("Recipe id is required");
            }
            conditions = conditions.stream().map(condition -> List.copyOf(new ObjectLinkedOpenHashSet<>(condition))).toList();
        }
    }

    private record Anchor<K>(String recipeId, Set<K> keys) {}
}
