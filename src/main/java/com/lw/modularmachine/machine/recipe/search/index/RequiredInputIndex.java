package com.lw.modularmachine.machine.recipe.search.index;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.util.LinkedHashSet;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Immutable necessary-input anchors shared by resource-specific adapters and
 * the generic planner. Keys must be immutable, and every supplied key must be
 * required for its recipe. No quantities, resource access or production
 * authority live here.
 */
@ApiStatus.Internal
public final class RequiredInputIndex<K> {
  private final List<Anchor<K>> anchors;
  private final Object2IntMap<String> ranksById;
  private final Object2ObjectMap<K, IntList> ranksByAnchor;
  private final IntList ranksWithoutAnchor;

  /**
   * The list order must be the owning catalog's priority/ID order. Resource
   * indexes combined in one query must use that same catalog and rank space.
   */
  public RequiredInputIndex(List<RecipeInputs<K>> recipes) {
    var frequency = new Object2IntOpenHashMap<K>();
    frequency.defaultReturnValue(0);
    for (var recipe : recipes) {
      for (var key : recipe.keys()) {
        frequency.addTo(key, 1);
      }
    }
    var compiled = new ArrayList<Anchor<K>>(recipes.size());
    var ids = new Object2IntOpenHashMap<String>();
    ids.defaultReturnValue(-1);
    var anchored = new Object2ObjectOpenHashMap<K, IntArrayList>();
    var unanchored = new IntArrayList();
    for (var recipe : recipes) {
      int rank = compiled.size();
      if (ids.put(recipe.recipeId(), rank) != -1) {
        throw new IllegalArgumentException("Duplicate recipe ID: " + recipe.recipeId());
      }
      K anchor = null;
      for (var key : recipe.keys()) {
        if (anchor == null || frequency.get(key) < frequency.get(anchor)) {
          anchor = key;
        }
      }
      compiled.add(new Anchor<>(recipe.recipeId(), anchor));
      if (anchor == null) {
        unanchored.add(rank);
      } else {
        anchored.computeIfAbsent(anchor, ignored -> new IntArrayList()).add(rank);
      }
    }
    var frozen = new Object2ObjectOpenHashMap<K, IntList>(anchored.size());
    anchored.object2ObjectEntrySet()
        .forEach(entry -> frozen.put(entry.getKey(), IntLists.unmodifiable(entry.getValue())));
    anchors = List.copyOf(compiled);
    ranksById = Object2IntMaps.unmodifiable(ids);
    ranksByAnchor = Object2ObjectMaps.unmodifiable(frozen);
    ranksWithoutAnchor = IntLists.unmodifiable(unanchored);
  }

  public boolean hasAnchors() {
    return !ranksByAnchor.isEmpty();
  }

  /** Null means this resource cannot exclude the recipe by an input anchor. */
  public @Nullable K anchorKey(int rank) {
    return anchors.get(rank).key();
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
      if (allowedIds == null || allowedIds.contains(anchors.get(rank).recipeId())) {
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
    var anchor = anchorKey(rank);

    return anchor == null || available.contains(anchor);
  }

  private boolean preferIdLookup(Set<K> available, int allowedCount) {
    if (allowedCount <= 1
        || allowedCount <= ranksWithoutAnchor.size() + Math.min(available.size(), ranksByAnchor.size())) {
      return true;
    }
    return countMatches(available, allowedCount) >= allowedCount;
  }

  private int countMatches(Set<K> available, int stopAt) {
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

  /** Distinct required keys retain declaration order for equal-frequency ties. */
  public record RecipeInputs<K>(String recipeId, List<K> keys) {
    public RecipeInputs {
      if (recipeId == null || recipeId.isBlank()) {
        throw new IllegalArgumentException("Recipe id is required");
      }
      keys = List.copyOf(new LinkedHashSet<>(keys));
    }
  }

  private record Anchor<K>(String recipeId, K key) {
  }
}
