package com.lw.modularmachine.api.recipe.search;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import java.util.List;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;
import java.util.ArrayDeque;
import java.util.ArrayList;

/**
 * Bounded, immutable necessary-input binding for one compiled recipe.
 *
 * <p>Each resource group is required (AND); alternatives inside a group are
 * accepted as one group (OR). This is only a candidate exclusion proof. The
 * recipe's authoritative matcher and resource preparation still run after the
 * candidate query.</p>
 */
public record RecipeSearchBinding(
    List<ItemGroup> requiredItems,
    List<FluidGroup> requiredFluids,
    List<ChemicalGroup> requiredChemicals,
    List<EnergyPort> requiredEnergyPorts,
    RecipeSearchCondition condition) {
  public static final int MAX_GROUPS = 256;
  public static final int MAX_CONDITION_NODES = 4096;
  public static final int MAX_CONDITION_DEPTH = 32;

  public RecipeSearchBinding(List<ItemGroup> requiredItems) {
    this(requiredItems, List.of(), List.of(), List.of());
  }

  public RecipeSearchBinding(List<ItemGroup> requiredItems, List<FluidGroup> requiredFluids) {
    this(requiredItems, requiredFluids, List.of(), List.of());
  }

  public RecipeSearchBinding(List<ItemGroup> requiredItems, List<FluidGroup> requiredFluids, List<ChemicalGroup> requiredChemicals) {
    this(requiredItems, requiredFluids, requiredChemicals, List.of());
  }

  public RecipeSearchBinding(List<ItemGroup> requiredItems, List<FluidGroup> requiredFluids, List<ChemicalGroup> requiredChemicals, List<EnergyPort> requiredEnergyPorts) {
    this(requiredItems, requiredFluids, requiredChemicals, requiredEnergyPorts, null);
  }

  /** Builds a binding from an explicit per-row AND/OR expression. */
  public RecipeSearchBinding(RecipeSearchCondition condition) {
    this(List.of(), List.of(), List.of(), List.of(), Objects.requireNonNull(condition, "condition"));
  }

  public RecipeSearchBinding {
    requiredItems = List.copyOf(Objects.requireNonNull(requiredItems, "requiredItems"));
    requiredFluids = List.copyOf(Objects.requireNonNull(requiredFluids, "requiredFluids"));
    requiredChemicals = List.copyOf(Objects.requireNonNull(requiredChemicals, "requiredChemicals"));
    requiredEnergyPorts = List.copyOf(Objects.requireNonNull(requiredEnergyPorts, "requiredEnergyPorts"));
    if (condition == null) {
      var rows = new ArrayList<RecipeSearchCondition>();
      requiredItems.forEach(row -> rows.add(new RecipeSearchCondition.Item(row)));
      requiredFluids.forEach(row -> rows.add(new RecipeSearchCondition.Fluid(row)));
      requiredChemicals.forEach(row -> rows.add(new RecipeSearchCondition.Chemical(row)));
      requiredEnergyPorts.forEach(row -> rows.add(new RecipeSearchCondition.EnergyPort(row)));
      condition = RecipeSearchCondition.all(rows);
    } else {
      // Bound expression traversal before deriving compatibility row views.
      validateCondition(condition);
      var rows = new ArrayList<ItemGroup>();
      var fluids = new ArrayList<FluidGroup>();
      var chemicals = new ArrayList<ChemicalGroup>();
      var energies = new ArrayList<EnergyPort>();
      collect(condition, rows, fluids, chemicals, energies);
      requiredItems = List.copyOf(rows);
      requiredFluids = List.copyOf(fluids);
      requiredChemicals = List.copyOf(chemicals);
      requiredEnergyPorts = List.copyOf(energies);
    }
    if (requiredItems.size() > MAX_GROUPS || requiredFluids.size() > MAX_GROUPS
        || requiredChemicals.size() > MAX_GROUPS || requiredEnergyPorts.size() > MAX_GROUPS) {
      throw new IllegalArgumentException("Recipe search binding exceeds the group limit");
    }
    validateCondition(condition);
  }

  private static void collect(RecipeSearchCondition root, List<ItemGroup> items, List<FluidGroup> fluids, List<ChemicalGroup> chemicals, List<EnergyPort> energyPorts) {
    var pending = new ArrayDeque<RecipeSearchCondition>();
    pending.push(root);
    while (!pending.isEmpty()) {
      var condition = pending.pop();
      switch (condition) {
        case RecipeSearchCondition.All all -> all.conditions().forEach(pending::push);
        case RecipeSearchCondition.Any any -> any.conditions().forEach(pending::push);
        case RecipeSearchCondition.Item item -> items.add(item.requirement());
        case RecipeSearchCondition.Fluid fluid -> fluids.add(fluid.requirement());
        case RecipeSearchCondition.Chemical chemical -> chemicals.add(chemical.requirement());
        case RecipeSearchCondition.EnergyPort energy -> energyPorts.add(energy.requirement());
        case RecipeSearchCondition.Unsupported ignored -> {
          // Unsupported leaves have no typed requirement to expose.
        }
      }
      if (items.size() + fluids.size() + chemicals.size() + energyPorts.size() > MAX_GROUPS) {
        throw new IllegalArgumentException("Recipe search binding exceeds the group limit");
      }
    }
  }

  private static void validateCondition(RecipeSearchCondition root) {
    record Visit(RecipeSearchCondition condition, int depth) {
    }
    var pending = new ArrayDeque<Visit>();
    pending.push(new Visit(root, 1));
    int visited = 0;
    while (!pending.isEmpty()) {
      var visit = pending.pop();
      if (++visited > MAX_CONDITION_NODES || visit.depth() > MAX_CONDITION_DEPTH) {
        throw new IllegalArgumentException("Recipe search condition expression exceeds its bound");
      }
      if (visit.condition() instanceof RecipeSearchCondition.All all) {
        all.conditions().forEach(child -> pending.push(new Visit(child, visit.depth() + 1)));
      } else if (visit.condition() instanceof RecipeSearchCondition.Any any) {
        any.conditions().forEach(child -> pending.push(new Visit(child, visit.depth() + 1)));
      }
    }
  }

  /** Stable port presence only; this carries no FE stock, capacity, throughput or payment proof. */
  public record EnergyPort(RecipeModifier.Io io, String selector) {
    private static final int MAX_SELECTOR_LENGTH = 64;

    public EnergyPort {
      Objects.requireNonNull(io, "io");
      Objects.requireNonNull(selector, "selector");
      if (selector.length() > MAX_SELECTOR_LENGTH || !selector.isEmpty() && !selector.matches("[a-zA-Z0-9_.:-]+")) {
        throw new IllegalArgumentException("Invalid resource selector");
      }
    }
  }

  /** Chemical identity alternatives are coarse anchors; exact amounts remain authoritative later. */
  public record ChemicalGroup(String selector, List<ResourceLocation> alternatives) {
    private static final int MAX_SELECTOR_LENGTH = 64;

    public ChemicalGroup {
      Objects.requireNonNull(selector, "selector");
      if (selector.length() > MAX_SELECTOR_LENGTH || !selector.isEmpty() && !selector.matches("[a-zA-Z0-9_.:-]+")) {
        throw new IllegalArgumentException("Invalid resource selector");
      }
      alternatives = List.copyOf(Objects.requireNonNull(alternatives, "alternatives").stream().distinct().toList());
      if (alternatives.isEmpty() || alternatives.size() > ItemInputMatcher.MAX_MEMBERS) {
        throw new IllegalArgumentException("Chemical alternatives must be nonempty and bounded");
      }
    }
  }

  /** Fluid identity alternatives are coarse anchors; components and amount remain authoritative later. */
  public record FluidGroup(String selector, List<ResourceLocation> alternatives) {
    private static final int MAX_SELECTOR_LENGTH = 64;

    public FluidGroup {
      Objects.requireNonNull(selector, "selector");
      if (selector.length() > MAX_SELECTOR_LENGTH || !selector.isEmpty() && !selector.matches("[a-zA-Z0-9_.:-]+")) {
        throw new IllegalArgumentException("Invalid resource selector");
      }
      alternatives = List.copyOf(Objects.requireNonNull(alternatives, "alternatives").stream().distinct().toList());
      if (alternatives.isEmpty() || alternatives.size() > ItemInputMatcher.MAX_MEMBERS) {
        throw new IllegalArgumentException("Fluid alternatives must be nonempty and bounded");
      }
    }
  }

  public record ItemGroup(String selector, ItemInputMatcher matcher, boolean captureItemAlias) {
    private static final int MAX_SELECTOR_LENGTH = 64;

    public ItemGroup(String selector, ItemInputMatcher matcher) {
      this(selector, matcher, false);
    }

    public ItemGroup {
      Objects.requireNonNull(selector, "selector");
      if (selector.length() > MAX_SELECTOR_LENGTH || !selector.isEmpty() && !selector.matches("[a-zA-Z0-9_.:-]+")) {
        throw new IllegalArgumentException("Invalid resource selector");
      }
      Objects.requireNonNull(matcher, "matcher");
      if (captureItemAlias && !(matcher instanceof ItemInputMatcher.ItemId)) {
        throw new IllegalArgumentException("Only an item-id input can request an item alias");
      }
    }
  }
}
