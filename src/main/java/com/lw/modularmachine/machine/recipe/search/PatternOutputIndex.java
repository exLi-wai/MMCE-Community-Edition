package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.PatternRecipeChecks;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.core.HolderLookup;

/**
 * Catalog-owned exact output postings. A match is never proof of a payable
 * declaration.
 */
final class PatternOutputIndex {
  private static final int MAX_KEYS = 8192;
  private static final int MAX_REFERENCES = 65_536;

  private record Output(PatternResourceKey key, long amount) {
  }

  private final Map<Output, IntArrayList> postings = new HashMap<>();
  private final BitSet fallback = new BitSet();
  private int references;
  private boolean full;

  PatternOutputIndex(CompiledRecipeSet<ItemResourceKey> recipes, Map<String, MachineRecipe> definitions, HolderLookup.Provider registries) {
    for (var entry : recipes.entries()) {
      var recipe = definitions.get(entry.recipe.id());
      if (full
          || recipe == null
          || StartupItemIndex.hasItemCallbacks(recipe)
          || !entry.recipe.interfaceInputs().isEmpty()
          || recipe.ingredientArrays().inputs().stream().anyMatch(group -> group.optional() || !group.recipeModifiers().isEmpty())) {
        fallback.set(entry.rank);
        continue;
      }
      var outputs = PatternRecipeChecks.fixedOutputs(recipe, registries);
      if (outputs == null) {
        fallback.set(entry.rank);
        continue;
      }
      for (var row : outputs.entrySet()) {
        var key = new Output(row.getKey(), row.getValue());
        if (references == MAX_REFERENCES || postings.size() == MAX_KEYS && !postings.containsKey(key)) {
          // Even a partially indexed rank is always included on overflow.
          full = true;
          fallback.set(entry.rank);
          break;
        }
        postings.computeIfAbsent(key, ignored -> new IntArrayList()).add(entry.rank);
        references++;
      }
    }
  }

  boolean full() {
    return full;
  }

  /**
   * Union advertised outputs under the caller's budget, before intersecting the
   * input seed.
   */
  final class Query {
    private final Iterator<Map.Entry<PatternResourceKey, Long>> outputs;
    private final BitSet ranks = (BitSet) fallback.clone();
    private final BitSet allowed;
    private final int allowedCount;
    private IntArrayList posting;
    private int cursor;
    private int probe = -1;

    Query(PatternRecipeDefinition definition, BitSet seed, BitSet filter) {
      outputs = definition.outputs().entrySet().iterator();
      if (seed != null && filter != null) {
        seed.and(filter);
      }
      allowed = seed != null ? seed : filter;
      allowedCount = allowed == null ? Integer.MAX_VALUE : allowed.cardinality();
      if (allowed != null) {
        ranks.and(allowed);
      }
    }

    int advance(int budget) {
      int used = 0;
      while (used < budget && !complete()) {
        used++;
        if (probe >= 0) {
          // A common output can have thousands of ranks while only a few
          // survived the input thresholds or this thread's admission filter.
          if (Arrays.binarySearch(posting.elements(), 0, posting.size(), probe) >= 0) {
            ranks.set(probe);
          }
          probe = allowed.nextSetBit(probe + 1);
        } else if (posting != null && cursor < posting.size()) {
          int rank = posting.getInt(cursor++);
          if (allowed == null || allowed.get(rank)) {
            ranks.set(rank);
          }
        } else {
          var entry = outputs.next();
          posting = postings.get(new Output(entry.getKey(), entry.getValue()));
          cursor = 0;
          if (posting != null && allowedCount < posting.size()) {
            probe = allowed.nextSetBit(0);
            cursor = posting.size();
          }
        }
      }
      return used;
    }

    boolean complete() {
      return allowedCount == 0 || !outputs.hasNext() && probe < 0 && (posting == null || cursor == posting.size());
    }

    BitSet candidates() {
      if (!complete()) {
        throw new IllegalStateException("Pattern output query is incomplete");
      }
      return ranks;
    }
  }
}
