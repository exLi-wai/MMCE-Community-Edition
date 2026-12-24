package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.execution.RecipeOutputClaims;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;

import com.google.common.base.Suppliers;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Immutable, reusable candidate order and checked exact-key demand totals. No
 * registry/world reads.
 */
public final class CompiledRecipeSet<K> {

    private final List<Entry<K>> entries;
    private final List<RecipeCandidate<K>> candidates;
    private final Set<K> outputKeys;
    private final Object2ObjectMap<String, Entry<K>> byId;
    private final RequiredInputIndex<K> inputIndex;
    private final Supplier<ResourceInputQuery> unanchoredInputs;

    public CompiledRecipeSet(Collection<RecipeCandidate<K>> candidates) {
        var ids = new ObjectOpenHashSet<String>();
        var pending = new ArrayList<Pending<K>>();
        var keys = new ObjectOpenHashSet<K>();
        for (var recipe : candidates) {
            if (!ids.add(recipe.id())) {
                throw new IllegalArgumentException("Duplicate recipe ID: " + recipe.id());
            }
            var counts = demands(recipe);
            pending.add(counts);
            keys.addAll(counts.keys());
        }
        pending.sort(
                Comparator.<Pending<K>>comparingInt(entry -> entry.recipe().priority()).reversed()
                        .thenComparing(entry -> entry.recipe().id()));
        inputIndex = new RequiredInputIndex<>(
                pending.stream().map(
                        entry -> new RequiredInputIndex.RecipeInputs<>(entry.recipe().id(), List.copyOf(entry.input().keySet())))
                        .toList());
        var compiled = new ArrayList<Entry<K>>(pending.size());
        for (var entry : pending) {
            int rank = compiled.size();
            compiled.add(new Entry<>(rank, entry.recipe(), entry.input(), entry.output(), inputIndex.anchorKey(rank)));
        }
        entries = List.copyOf(compiled);
        this.candidates = entries.stream().map(entry -> entry.recipe).toList();
        unanchoredInputs = Suppliers.memoize(() -> {
            var rows = this.candidates.stream()
                    .map(candidate -> new RequiredInputIndex.RecipeInputs<String>(candidate.id(), List.of())).toList();
            return new RequiredInputQuery<>(new RequiredInputIndex<>(rows), Set.of());
        });
        outputKeys = Set.copyOf(keys);
        var indexed = new Object2ObjectOpenHashMap<String, Entry<K>>(entries.size());
        for (var entry : entries) {
            indexed.put(entry.recipe.id(), entry);
        }
        byId = Object2ObjectMaps.unmodifiable(indexed);
    }

    public Set<K> outputKeys() {
        return outputKeys;
    }

    public int size() {
        return entries.size();
    }

    public List<RecipeCandidate<K>> candidates() {
        return candidates;
    }

    /**
     * Shared rank order for resources checked only after selecting a candidate.
     * Cursors remain per search.
     */
    public ResourceInputQuery unanchoredInputs() {
        return unanchoredInputs.get();
    }

    /** Immutable necessary-key index shared with the matching resource adapter. */
    public RequiredInputIndex<K> inputIndex() {
        return inputIndex;
    }

    /**
     * Returns candidates restricted by stable IDs without rebuilding or sorting the
     * compiled catalog. ID lookups do not scan unrelated recipes.
     */
    List<RecipeCandidate<K>> candidatesFor(Set<String> allowedIds) {
        if (allowedIds == null) {
            return candidates();
        }
        if (allowedIds.isEmpty()) {
            return List.of();
        }
        if (allowedIds.size() == 1) {
            var entry = byId.get(allowedIds.iterator().next());
            return entry == null ? List.of() : List.of(entry.recipe);
        }
        var selected = new BitSet(entries.size());
        for (var id : allowedIds) {
            var entry = byId.get(id);
            if (entry != null) {
                selected.set(entry.rank);
            }
        }

        return candidatesAt(selected);
    }

    int rankOf(String recipeId) {
        var entry = byId.get(recipeId);
        return entry == null ? -1 : entry.rank;
    }

    public Optional<RecipeCandidate<K>> candidate(String id) {
        return Optional.ofNullable(byId.get(id)).map(entry -> entry.recipe);
    }

    List<Entry<K>> entries() {
        return entries;
    }

    List<Entry<K>> entriesFor(ResourceSnapshot<K> snapshot, boolean outputOnly) {
        return entriesFor(snapshot, outputOnly, null);
    }

    List<Entry<K>> entriesFor(ResourceSnapshot<K> snapshot, boolean outputOnly, Set<String> allowedIds) {
        if (outputOnly || entries.isEmpty()) {
            return entries;
        }
        var selected = inputIndex.select(snapshot.inputs().keySet(), allowedIds);
        var result = new ArrayList<Entry<K>>(selected.cardinality());
        for (int rank = selected.nextSetBit(0); rank >= 0; rank = selected.nextSetBit(rank + 1)) {
            result.add(entries.get(rank));
        }

        return List.copyOf(result);
    }

    /**
     * Materializes query ranks from this catalog in its stable priority/ID order.
     */
    List<RecipeCandidate<K>> candidatesAt(BitSet selected) {
        var result = new ArrayList<RecipeCandidate<K>>(selected.cardinality());
        for (int rank = selected.nextSetBit(0); rank >= 0; rank = selected.nextSetBit(rank + 1)) {
            result.add(entries.get(rank).recipe);
        }

        return List.copyOf(result);
    }

    static final class Entry<K> {

        final int rank;
        final RecipeCandidate<K> recipe;
        final Object2LongMap<K> input;
        final List<K> outputKeys;
        final Object2IntMap<K> outputIndices;
        final List<RecipeCandidate.Output<K>> overflowOutputs;
        final K anchorKey;
        final long anchorAmount;
        private final long[] amounts;
        private final RecipeOutputClaims.FrozenRows<K> frozen;

        Entry(RecipeCandidate<K> recipe, RecipeOutputClaims.FrozenRows<K> rows) {
            rank = 0;
            this.recipe = recipe;
            input = Object2LongMaps.emptyMap();
            anchorKey = null;
            anchorAmount = 0;
            outputKeys = rows.requiredKeys();
            outputIndices = rows.indices();
            overflowOutputs = rows.overflow();
            frozen = rows;
            amounts = null;
        }

        Entry(int rank, RecipeCandidate<K> recipe, Object2LongMap<K> input, Map<K, Long> output, K anchor) {
            this.rank = rank;
            frozen = null;
            this.recipe = recipe;
            overflowOutputs = recipe.outputs() instanceof RecipeOutputClaims.FrozenRows<K> rows ? rows.overflow() : recipe
                    .outputs().stream().filter(RecipeCandidate.Output::ignoreOutputCheck).toList();
            this.input = Object2LongMaps.unmodifiable(input);
            anchorKey = anchor;
            anchorAmount = anchor == null ? 0 : input.getLong(anchor);
            outputKeys = List.copyOf(output.keySet());
            var indices = new Object2IntOpenHashMap<K>(outputKeys.size());
            indices.defaultReturnValue(-1);
            for (int i = 0; i < outputKeys.size(); i++) {
                indices.put(outputKeys.get(i), i);
            }
            outputIndices = Object2IntMaps.unmodifiable(indices);
            amounts = output instanceof Object2LongMap<K> primitive ? primitive.values().toLongArray() : output.values()
                    .stream().mapToLong(Long::longValue).toArray();
        }

        long[] outputAmounts() {
            return frozen == null ? amounts.clone() : frozen.copyAmounts();
        }
    }

    static <K> Entry<K> compileCandidate(RecipeCandidate<K> recipe) {
        var counts = demands(recipe);
        var anchor = counts.input().isEmpty() ? null : counts.input().keySet().iterator().next();
        return new Entry<>(0, recipe, counts.input(), counts.output(), anchor);
    }

    /** Keeps candidate identity while physical input allocation owns its proof. */
    static <K> Entry<K> compileOutputCandidate(RecipeCandidate<K> recipe) {
        var counts = demands(recipe);

        return new Entry<>(0, recipe, Object2LongMaps.emptyMap(), counts.output(), null);
    }

    static <K> Entry<K> paidOutputs(RecipeCandidate<K> recipe) {
        if (recipe.outputs() instanceof RecipeOutputClaims.FrozenRows<K> rows) {
            return new Entry<>(recipe, rows);
        }
        var totals = new Object2LongLinkedOpenHashMap<K>();
        for (var row : recipe.outputs()) {
            if (!row.ignoreOutputCheck()) {
                totals.mergeLong(row.key(), row.count(), Math::addExact);
            }
        }
        return new Entry<>(0, recipe, Object2LongMaps.emptyMap(), totals, null);
    }

    private static <K> Pending<K> demands(RecipeCandidate<K> recipe) {
        var input = new Object2LongLinkedOpenHashMap<K>();
        var output = new Object2LongLinkedOpenHashMap<K>();
        var keys = new ObjectOpenHashSet<K>();
        try {
            for (var demand : recipe.inputs()) {
                input.mergeLong(demand.key(), demand.count(), Math::addExact);
            }
            for (var demand : recipe.outputs()) {
                keys.add(demand.key());
                if (!demand.ignoreOutputCheck()) {
                    output.mergeLong(demand.key(), demand.count(), Math::addExact);
                }
            }
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("Demand overflow in recipe " + recipe.id(), overflow);
        }
        return new Pending<>(recipe, input, output, keys);
    }

    private record Pending<K>(RecipeCandidate<K> recipe, Object2LongMap<K> input, Object2LongMap<K> output, Set<K> keys) {}
}
