package com.lw.modularmachine.machine.recipe.search;

import it.unimi.dsi.fastutil.objects.Object2LongMap;

import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.Set;

/** Immutable resource view used by the pure recipe planner. */
public record ResourceSnapshot<K>(long revision, Map<K, Long> inputs, List<OutputSlot<K>> outputs) {

    public ResourceSnapshot {
        if (revision < 0) {
            throw new IllegalArgumentException("revision must be non-negative");
        }
        inputs = inputs instanceof OwnedInputs<?> ? inputs : Map.copyOf(Objects.requireNonNull(inputs, "inputs"));
        outputs = outputs instanceof OwnedOutputs<?> ? outputs : List.copyOf(Objects.requireNonNull(outputs, "outputs"));
        if (!(inputs instanceof OwnedInputs<?>)) {
            for (var entry : inputs.entrySet()) {
                if (entry.getKey() instanceof String text && text.isBlank() || entry.getValue() < 0) {
                    throw new IllegalArgumentException("Invalid input resource");
                }
            }
        }
    }

    /** Transfers completed owner-built snapshots without a second full copy. */
    static <K> ResourceSnapshot<K> takeOwnership(long revision, Map<K, Long> inputs, List<OutputSlot<K>> outputs) {
        return new ResourceSnapshot<>(revision, new OwnedInputs<>(inputs), new OwnedOutputs<>(outputs));
    }

    private static final class OwnedInputs<K> extends AbstractMap<K, Long> {

        private final Map<K, Long> values;
        private final Map<K, Long> readOnly;

        private OwnedInputs(Map<K, Long> values) {
            this.values = Objects.requireNonNull(values, "inputs");
            // JDK entry wrappers also reject Entry.setValue; fastutil's set wrapper
            // alone only prevents changes to the entry set itself.
            readOnly = Collections.unmodifiableMap(values);
        }

        @Override
        public Long get(Object key) {
            return values.get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            return values.containsKey(key);
        }

        @Override
        public Set<K> keySet() {
            return readOnly.keySet();
        }

        @Override
        public Set<Entry<K, Long>> entrySet() {
            return readOnly.entrySet();
        }

        @Override
        public int size() {
            return values.size();
        }
    }

    private static final class OwnedOutputs<K> extends AbstractList<OutputSlot<K>> implements RandomAccess {

        private final List<OutputSlot<K>> values;

        private OwnedOutputs(List<OutputSlot<K>> values) {
            this.values = Collections.unmodifiableList(Objects.requireNonNull(values, "outputs"));
        }

        @Override
        public OutputSlot<K> get(int index) {
            return values.get(index);
        }

        @Override
        public int size() {
            return values.size();
        }
    }

    public long inputCount(K key) {
        Objects.requireNonNull(key, "key");
        if (inputs instanceof OwnedInputs<K> owned && owned.values instanceof Object2LongMap<K> primitive) {
            return primitive.getLong(key);
        }
        return inputs.getOrDefault(key, 0L);
    }

    /**
     * Nonempty limits restrict accepted keys; an empty map preserves the
     * unrestricted test model.
     */
    public interface SlotLimit<K> {

        long capacityFor(K key, long capacity);
    }

    private record KeyLimits<K>(Map<K, Long> values) implements SlotLimit<K> {

        @Override
        public long capacityFor(K key, long capacity) {
            return values.isEmpty() ? capacity : values.getOrDefault(key, 0L);
        }
    }

    public record OutputSlot<K>(K key, long count, long capacity, SlotLimit<K> limits) {

        public OutputSlot(K key, long count, long capacity) {
            this(key, count, capacity, Map.of());
        }

        public OutputSlot(K key, long count, long capacity, Map<K, Long> limits) {
            this(key, count, capacity, new KeyLimits<>(Map.copyOf(limits)));
            for (long limit : limits.values()) {
                if (limit < 0 || limit > capacity) {
                    throw new IllegalArgumentException("Invalid key-specific capacity");
                }
            }
        }

        public OutputSlot {
            if (key instanceof String text && text.isBlank()) {
                throw new IllegalArgumentException("Blank output key");
            }
            if (count < 0 || capacity < 0 || count > capacity) {
                throw new IllegalArgumentException("Invalid output slot");
            }
            if (key == null && count != 0) {
                throw new IllegalArgumentException("Empty slot cannot contain items");
            }
            Objects.requireNonNull(limits, "limits");
        }

        public long capacityFor(K requested) {
            Objects.requireNonNull(requested, "requested");
            return limits.capacityFor(requested, capacity);
        }

        public boolean canAccept(K requested) {
            return count < capacityFor(requested) && (key == null || key.equals(requested));
        }
    }
}
