package com.lw.modularmachine.machine.recipe.search;

import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.Set;

/**
 * Read-only reservation produced by a successful search; it has not changed
 * storage.
 */
public record RecipePlan<K>(
    long sourceRevision,
    RecipeCandidate<K> candidate,
    Map<K, Long> consumed,
    List<Insertion<K>> insertions) {
  public RecipePlan {
    if (sourceRevision < 0) {
      throw new IllegalArgumentException("sourceRevision must be non-negative");
    }
    Objects.requireNonNull(candidate, "candidate");
    consumed = consumed instanceof OwnedConsumption<?> ? consumed : Map.copyOf(consumed);
    insertions = insertions instanceof OwnedInsertions<?> ? insertions : List.copyOf(insertions);
    if (!(consumed instanceof OwnedConsumption<?>)) {
      for (var entry : consumed.entrySet()) {
        if (entry.getKey() instanceof String text && text.isBlank() || entry.getValue() <= 0) {
          throw new IllegalArgumentException("Invalid consumption");
        }
      }
    }
  }

  /**
   * Transfers a privately completed insertion list and shares catalog-validated,
   * immutable consumption. The caller relinquishes all mutation of both values;
   * each insertion has already passed its record constructor validation.
   */
  static <K> RecipePlan<K> takeOwnership(long sourceRevision, RecipeCandidate<K> candidate, Map<K, Long> consumed, List<Insertion<K>> insertions) {
    return new RecipePlan<>(sourceRevision, candidate, new OwnedConsumption<>(consumed), new OwnedInsertions<>(insertions));
  }

  private static final class OwnedConsumption<K> extends AbstractMap<K, Long> {
    private final Map<K, Long> values;

    private OwnedConsumption(Map<K, Long> values) {
      this.values = Collections.unmodifiableMap(Objects.requireNonNull(values, "consumed"));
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
    public int size() {
      return values.size();
    }

    @Override
    public Set<Entry<K, Long>> entrySet() {
      return values.entrySet();
    }
  }

  private static final class OwnedInsertions<K> extends AbstractList<Insertion<K>> implements RandomAccess {
    private final List<Insertion<K>> values;

    private OwnedInsertions(List<Insertion<K>> values) {
      this.values = Collections.unmodifiableList(Objects.requireNonNull(values, "insertions"));
    }

    @Override
    public Insertion<K> get(int index) {
      return values.get(index);
    }

    @Override
    public int size() {
      return values.size();
    }
  }

  public record Insertion<K>(int slot, K key, long count) {
    public Insertion {
      Objects.requireNonNull(key, "key");
      if (slot < 0 || key instanceof String text && text.isBlank() || count <= 0) {
        throw new IllegalArgumentException("Invalid insertion");
      }
    }
  }
}
