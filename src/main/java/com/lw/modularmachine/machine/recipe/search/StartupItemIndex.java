package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemRecipeIndex;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Internal catalog index for one instance of native startup item demand. Each
 * threshold is an independent necessary condition, never an allocation. Other
 * phases and resource domains retain their own queries and admission policies.
 */
final class StartupItemIndex {
  private static final int MAX_THRESHOLDS = 8192;
  private static final int MAX_REFERENCES = 65_536;

  static final class Threshold {
    final int id;
    final long amount;
    private final BitSet ranks = new BitSet();

    private Threshold(int id, long amount) {
      this.id = id;
      this.amount = amount;
    }

    void includeRanks(BitSet affected) {
      affected.or(ranks);
    }

    boolean neededBefore(int limit) {
      return ranks.nextSetBit(0) < limit;
    }
  }

  private final Map<ItemResourceKey, List<Threshold>> byKey;
  private final int[][] conditions;
  private final RecipeSearchFailureLedger empty;
  private final BitSet untrackedDemand;
  private final BitSet exactParallelDemand;

  private StartupItemIndex(Map<ItemResourceKey, TreeMap<Long, Threshold>> thresholds, List<List<Threshold>> rows, BitSet untrackedDemand, BitSet exactParallelDemand) {
    this.untrackedDemand = untrackedDemand;
    this.exactParallelDemand = exactParallelDemand;
    var sorted = new HashMap<ItemResourceKey, List<Threshold>>();
    thresholds.forEach((key, values) -> sorted.put(key, List.copyOf(values.values())));
    byKey = Map.copyOf(sorted);
    conditions = new int[rows.size()][];
    // Cheap, selective failures first. A missing common tag should not wake an
    // entire catalog of recipes which are independently short of another item.
    var order = Comparator.comparingInt((Threshold value) -> value.ranks.cardinality())
        .thenComparingInt(value -> value.id);
    for (int rank = 0; rank < rows.size(); rank++) {
      conditions[rank] = rows.get(rank).stream().sorted(order).mapToInt(value -> value.id).toArray();
    }
    empty = new RecipeSearchFailureLedger(conditions, sorted.values().stream().mapToInt(List::size).sum());
  }

  record Compilation(StartupItemIndex index, String fallback) {
  }

  static Compilation compile(CompiledRecipeSet<ItemResourceKey> recipes, Map<String, MachineRecipe> definitions, ItemRecipeIndex items) {
    if (recipes.size() < 2) {
      return new Compilation(null, "SINGLE_RECIPE");
    }
    var thresholds = new HashMap<ItemResourceKey, TreeMap<Long, Threshold>>();
    var rows = new ArrayList<List<Threshold>>(recipes.size());
    var untracked = new BitSet();
    var exactParallel = new BitSet();
    int references = 0;
    int nextId = 0;
    for (var candidate : recipes.candidates()) {
      int rank = rows.size();
      var definition = definitions.get(candidate.id());
      // Interface admission is fenced by the ticket. Even a partially dynamic
      // recipe must watch every mandatory row used by the presence query.
      if (definition == null
          || hasItemCallbacks(definition)
          || !definition.itemPayments().isEmpty()
          || definition.inputs().size() != candidate.inputs().size()
          || definition.ingredientArrays().inputs().stream().anyMatch(
              group -> group.optional()
                  || group.chance() != 1.0D
                  || !group.recipeModifiers().isEmpty()
                  || group.alternatives().stream().anyMatch(choice -> choice.chance() != 1.0D))) {
        untracked.set(rank);
      } else if (definition.ingredientArrays().inputs().isEmpty()
          && candidate.inputs().stream().noneMatch(
              input -> input.key().logicalMatcher() || input.key().ignoresComponents() || input.parallelUnaffected())) {
        exactParallel.set(rank);
      }
      // A repeated row may share capacity with another declaration. The
      // strongest individual bound is safe even for overlapping matchers.
      var bounds = new HashMap<ItemResourceKey, Long>();
      RecipeSearchExtensionRegistry.requiredItemRows(candidate, definition, (group, amount) -> {
        var key = ItemResourceKey.ofMatcher(group.matcher(), group.selector());
        if (amount > 0 && items.matchers().contains(key)) {
          bounds.merge(key, amount, Math::max);
        } else {
          untracked.set(rank);
        }
      });
      var row = new ArrayList<Threshold>(bounds.size());
      for (var entry : bounds.entrySet()) {
        var amounts = thresholds.computeIfAbsent(entry.getKey(), ignored -> new TreeMap<>());
        var threshold = amounts.get(entry.getValue());
        if (threshold == null) {
          if (nextId == MAX_THRESHOLDS) {
            return new Compilation(null, "THRESHOLD_LIMIT");
          }
          threshold = new Threshold(nextId++, entry.getValue());
          amounts.put(entry.getValue(), threshold);
        }
        if (++references > MAX_REFERENCES) {
          return new Compilation(null, "REFERENCE_LIMIT");
        }
        threshold.ranks.set(rank);
        row.add(threshold);
      }
      rows.add(row);
    }
    return thresholds.isEmpty() ? new Compilation(null, "NO_REQUIRED_ITEMS") : new Compilation(
        new StartupItemIndex(thresholds, rows, untracked, exactParallel),
        "NONE");
  }

  boolean hasUntrackedDemand(BitSet ranks) {
    return untrackedDemand.intersects(ranks);
  }

  boolean exactParallelDemand(int rank) {
    return exactParallelDemand.get(rank);
  }

  static boolean hasItemCallbacks(MachineRecipe definition) {
    return !definition.scriptOptions().itemCallbacks().isEmpty()
        || definition.ingredientArrays().inputs().stream().flatMap(group -> group.alternatives().stream())
            .anyMatch(choice -> choice.checker().isPresent() || !choice.modifiers().isEmpty());
  }

  List<Threshold> thresholds(ItemResourceKey key) {
    return byKey.getOrDefault(key, List.of());
  }

  static int upperBound(List<Threshold> thresholds, long amount) {
    int low = 0;
    int high = thresholds.size();
    while (low < high) {
      int mid = (low + high) >>> 1;
      if (thresholds.get(mid).amount <= amount) {
        low = mid + 1;
      } else {
        high = mid;
      }
    }
    return low;
  }

  int[] conditions(int rank) {
    return conditions[rank];
  }

  RecipeSearchFailureLedger.Update update(RecipeSearchFailureLedger previous, Map<ItemResourceKey, Long> inputs, Set<ItemResourceKey> changedKeys) {
    return new RecipeSearchFailureLedger.Update(
        this,
        previous == null ? empty : previous,
        inputs,
        previous == null ? null : changedKeys);
  }
}
