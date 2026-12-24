package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Required totals stay exact; explicit overflow output quantities retain
 * lossless long-sized segments.
 */
public final class RecipeOutputClaims<K> {

    private final Object2IntOpenHashMap<K> indices = new Object2IntOpenHashMap<>();
    private final List<K> requiredKeys = new ArrayList<>();
    private final LongArrayList amounts = new LongArrayList();
    private final List<RecipeCandidate.Output<K>> optional = new ArrayList<>();
    private final Set<K> keys = new HashSet<>();
    private FrozenRows<K> frozen;

    public RecipeOutputClaims() {
        indices.defaultReturnValue(-1);
    }

    public void add(K key, long amount, boolean ignored) {
        if (frozen != null) {
            throw new IllegalStateException("Output claims already frozen");
        }
        if (amount <= 0) {
            throw new IllegalArgumentException("Output claims require a positive quantity");
        }
        keys.add(key);
        if (!ignored) {
            int index = indices.putIfAbsent(key, requiredKeys.size());
            if (index < 0) {
                requiredKeys.add(key);
                amounts.add(amount);
            } else {
                amounts.set(index, Math.addExact(amounts.getLong(index), amount));
            }
            return;
        }
        if (optional.isEmpty() || !optional.getLast().key().equals(key)) {
            optional.add(new RecipeCandidate.Output<>(key, amount, false, true));
            return;
        }
        long previous = optional.removeLast().count();
        long available = Long.MAX_VALUE - previous;
        if (amount > available) {
            optional.addLast(new RecipeCandidate.Output<>(key, Long.MAX_VALUE, false, true));
            optional.add(new RecipeCandidate.Output<>(key, amount - available, false, true));
        } else {
            optional.addLast(new RecipeCandidate.Output<>(key, previous + amount, false, true));
        }
    }

    public List<RecipeCandidate.Output<K>> claims() {
        var result = new ArrayList<RecipeCandidate.Output<K>>();
        for (int index = 0; index < requiredKeys.size(); index++) {
            result.add(new RecipeCandidate.Output<>(requiredKeys.get(index), amounts.getLong(index)));
        }
        result.addAll(optional);

        return List.copyOf(result);
    }

    /** Transfers the accumulated rows to a reusable paid-output declaration. */
    public FrozenRows<K> freeze() {
        if (frozen == null) {
            frozen = new FrozenRows<>(this);
        }
        return frozen;
    }

    public static final class FrozenRows<K> extends AbstractList<RecipeCandidate.Output<K>> {

        private final List<K> requiredKeys;
        private final Object2IntMap<K> indices;
        private final LongArrayList amounts;
        private final List<RecipeCandidate.Output<K>> overflow;
        private final Set<K> keys;

        private FrozenRows(RecipeOutputClaims<K> source) {
            requiredKeys = Collections.unmodifiableList(source.requiredKeys);
            indices = Object2IntMaps.unmodifiable(source.indices);
            amounts = source.amounts;
            overflow = Collections.unmodifiableList(source.optional);
            keys = Collections.unmodifiableSet(source.keys);
        }

        public List<K> requiredKeys() {
            return requiredKeys;
        }

        public Object2IntMap<K> indices() {
            return indices;
        }

        public long[] copyAmounts() {
            return amounts.toLongArray();
        }

        public List<RecipeCandidate.Output<K>> overflow() {
            return overflow;
        }

        public Set<K> keys() {
            return keys;
        }

        @Override
        public int size() {
            return Math.addExact(requiredKeys.size(), overflow.size());
        }

        @Override
        public RecipeCandidate.Output<K> get(int index) {
            return index < requiredKeys.size() ? new RecipeCandidate.Output<>(
                    requiredKeys.get(index),
                    amounts.getLong(index)) : overflow.get(index - requiredKeys.size());
        }
    }
}
