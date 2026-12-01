package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.machine.network.NetworkPortResource;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

/**
 * Detached declaration proof only; physical allocation remains in the recipe
 * planner.
 */
final class PatternIngredientInputs {
  static final PatternIngredientInputs NONE = new PatternIngredientInputs(List.of());
  private static final int MAX_SEARCH_WORK = 65_536;
  private static final int MAX_FAILED_STATES = 4_096;

  private record Choice(ItemResourceKey matcher, PatternResourceKey prototype, long amount) {
  }

  private record Group(String selector, List<Choice> choices) {
  }

  private record PatternItem(PatternResourceKey key, ItemStack prototype) {
  }

  private record Input(Optional<PatternResourceKey> key, long amount) {
    private Input(PatternResourceKey key, long amount) {
      this(Optional.of(key), amount);
    }
  }

  private record State(int group, Map<PatternResourceKey, Long> selected) {
  }

  private final List<Group> groups;

  private PatternIngredientInputs(List<Group> groups) {
    this.groups = List.copyOf(groups);
  }

  /** Captured with the cached native declaration, never from live storage. */
  static PatternIngredientInputs capture(List<IngredientArrayData.Group> declarations, HolderLookup.Provider registries) {
    if (declarations.isEmpty()) {
      return NONE;
    }
    var groups = new ArrayList<Group>();
    for (var group : declarations) {
      if (group.optional()
          || group.chance() != 1
          || !group.resource().equals("item")
          || !group.recipeModifiers().isEmpty()) {
        throw new IllegalArgumentException("AE fixed orders require deterministic required item groups");
      }
      var choices = new ArrayList<Choice>();
      for (var choice : group.alternatives()) {
        if (choice.chance() != 1
            || choice.minAmount() != choice.maxAmount()
            || choice.checker().isPresent()
            || !choice.modifiers().isEmpty()) {
          throw new IllegalArgumentException("AE fixed orders cannot promise dynamic ingredient choices");
        }
        var prototype = choice.item().orElseThrow();
        var matcher = ItemResourceKey.of(prototype, registries);
        if (choice.match().equals("item")) {
          matcher = matcher.ignoringComponents();
        }
        choices.add(
            new Choice(
                matcher,
                PatternResourceKey.capture(new NetworkPortResource.Item(prototype), registries),
                choice.amount()));
      }
      groups.add(new Group(group.selector(), List.copyOf(choices)));
    }

    return new PatternIngredientInputs(groups);
  }

  /**
   * Choose one input per group using the pattern's exact keys as witnesses.
   * Unlisted alternatives may come from ordinary storage; they contribute no
   * quantity to a different declared key. A bounded proof failure exports no
   * promise.
   */
  Optional<Map<PatternResourceKey, Long>> resolve(Map<PatternResourceKey, Long> pattern, Map<PatternResourceKey, Long> nativeInputs, String selector, HolderLookup.Provider registries) {
    if (groups.isEmpty()) {
      return Optional.of(nativeInputs);
    }
    var items = new ArrayList<PatternItem>();
    for (var key : pattern.keySet()) {
      if (key.resource(registries) instanceof NetworkPortResource.Item item) {
        items.add(new PatternItem(key, item.stack()));
      }
    }
    var alternatives = new ArrayList<List<Input>>();
    for (var group : groups) {
      if (!group.selector().equals(selector)) {
        continue;
      }
      var options = new LinkedHashSet<Input>();
      for (var choice : group.choices()) {
        for (var item : items) {
          if (choice.matcher().matches(item.prototype())) {
            options.add(new Input(item.key(), choice.amount()));
          }
        }
        // An item-only choice may also use its declared prototype from ordinary
        // storage when the pattern names a different component variant.
        if (!pattern.containsKey(choice.prototype())) {
          options.add(new Input(choice.prototype(), choice.amount()));
        }
        if (choice.matcher().ignoresComponents()) {
          // Ingredient inputs also admit component variants outside the finite
          // declared key set. Ordinary storage must really supply this amount;
          // this proof-only option can never satisfy/debit a declared key.
          options.add(new Input(Optional.empty(), choice.amount()));
        }
      }
      var ordered = new ArrayList<>(options);
      ordered.sort(Comparator.comparingInt(input -> input.key().filter(pattern::containsKey).isPresent() ? 0 : 1));
      alternatives.add(List.copyOf(ordered));
    }
    if (alternatives.isEmpty()) {
      return Optional.of(nativeInputs);
    }
    alternatives.sort(Comparator.comparingInt(List::size));

    return new Search(pattern, nativeInputs, alternatives).resolve();
  }

  private static final class Search {
    private final Map<PatternResourceKey, Long> pattern;
    private final Map<PatternResourceKey, Long> nativeInputs;
    private final List<List<Input>> groups;
    private final List<PatternResourceKey> keys;
    private final long[][] remainingMaximum;
    private final Map<PatternResourceKey, Long> selected = new HashMap<>();
    private final HashSet<State> failed = new HashSet<>();
    private int work;

    private Search(Map<PatternResourceKey, Long> pattern, Map<PatternResourceKey, Long> nativeInputs, List<List<Input>> groups) {
      this.pattern = pattern;
      this.nativeInputs = nativeInputs;
      this.groups = groups;
      keys = List.copyOf(pattern.keySet());
      remainingMaximum = new long[groups.size() + 1][keys.size()];
      for (int group = groups.size() - 1; group >= 0; group--) {
        for (int key = 0; key < keys.size(); key++) {
          long maximum = 0;
          for (var input : groups.get(group)) {
            if (input.key().filter(keys.get(key)::equals).isPresent()) {
              maximum = Math.max(maximum, input.amount());
            }
          }
          long remaining = remainingMaximum[group + 1][key];
          remainingMaximum[group][key] = maximum > Long.MAX_VALUE - remaining ? Long.MAX_VALUE : maximum + remaining;
        }
      }
    }

    private Optional<Map<PatternResourceKey, Long>> resolve() {
      if (!choose(0)) {
        return Optional.empty();
      }
      var result = new HashMap<>(nativeInputs);
      selected.forEach((key, amount) -> result.merge(key, amount, Math::addExact));

      return Optional.of(Map.copyOf(result));
    }

    private boolean choose(int group) {
      if (++work > MAX_SEARCH_WORK || !reachable(group)) {
        return false;
      }
      if (group == groups.size()) {
        return true;
      }
      var state = new State(group, Map.copyOf(selected));
      if (failed.contains(state) || failed.size() >= MAX_FAILED_STATES) {
        return false;
      }
      for (var input : groups.get(group)) {
        if (++work > MAX_SEARCH_WORK) {
          return false;
        }
        if (input.key().isEmpty()) {
          if (choose(group + 1)) {
            return true;
          }
          continue;
        }
        var key = input.key().orElseThrow();
        long previous = selected.getOrDefault(key, 0L);
        long next;
        try {
          next = Math.addExact(previous, input.amount());
          Math.addExact(nativeInputs.getOrDefault(key, 0L), next);
        } catch (ArithmeticException overflow) {
          continue;
        }
        selected.put(key, next);
        if (choose(group + 1)) {
          return true;
        }
        if (previous == 0) {
          selected.remove(key);
        } else {
          selected.put(key, previous);
        }
      }
      failed.add(state);

      return false;
    }

    private boolean reachable(int group) {
      for (int index = 0; index < keys.size(); index++) {
        var key = keys.get(index);
        long wanted = pattern.get(key);
        long base = nativeInputs.getOrDefault(key, 0L);
        long additional = selected.getOrDefault(key, 0L);
        if (base > wanted
            || additional > wanted - base
            || wanted - base - additional > remainingMaximum[group][index]) {
          return false;
        }
      }

      return true;
    }
  }
}
