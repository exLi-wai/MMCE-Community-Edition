package com.lw.modularmachine.api.recipe.search;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.resources.ResourceLocation;

import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Bounded, immutable necessary-input binding for one compiled recipe.
 *
 * <p>
 * Each resource group is required (AND); alternatives inside a group are
 * accepted as one group (OR). This is only a candidate exclusion proof. The
 * recipe's authoritative matcher and resource preparation still run after the
 * candidate query.
 * </p>
 */
public record RecipeSearchBinding(
                                  List<ItemGroup> requiredItems,
                                  List<FluidGroup> requiredFluids,
                                  List<ChemicalGroup> requiredChemicals,
                                  List<EnergyPort> requiredEnergyHatches,
                                  RecipeSearchCondition condition) {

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

    public RecipeSearchBinding(List<ItemGroup> requiredItems, List<FluidGroup> requiredFluids, List<ChemicalGroup> requiredChemicals, List<EnergyPort> requiredEnergyHatches) {
        this(requiredItems, requiredFluids, requiredChemicals, requiredEnergyHatches, null);
    }

    /** Builds a binding from an explicit per-row AND/OR expression. */
    public RecipeSearchBinding(RecipeSearchCondition condition) {
        this(List.of(), List.of(), List.of(), List.of(), Objects.requireNonNull(condition, "condition"));
    }

    public RecipeSearchBinding(
                               List<ItemGroup> requiredItems,
                               List<FluidGroup> requiredFluids,
                               List<ChemicalGroup> requiredChemicals,
                               List<EnergyPort> requiredEnergyHatches,
                               @Nullable RecipeSearchCondition condition) {
        var copiedItems = List.copyOf(Objects.requireNonNull(requiredItems, "requiredItems"));
        var copiedFluids = List.copyOf(Objects.requireNonNull(requiredFluids, "requiredFluids"));
        var copiedChemicals = List.copyOf(Objects.requireNonNull(requiredChemicals, "requiredChemicals"));
        var copiedEnergyHatches = List.copyOf(Objects.requireNonNull(requiredEnergyHatches, "requiredEnergyPorts"));
        RecipeSearchCondition resolvedCondition;
        if (condition == null) {
            var rows = new ArrayList<RecipeSearchCondition>();
            copiedItems.forEach(row -> rows.add(new RecipeSearchCondition.Item(row)));
            copiedFluids.forEach(row -> rows.add(new RecipeSearchCondition.Fluid(row)));
            copiedChemicals.forEach(row -> rows.add(new RecipeSearchCondition.Chemical(row)));
            copiedEnergyHatches.forEach(row -> rows.add(new RecipeSearchCondition.EnergyPort(row)));
            resolvedCondition = RecipeSearchCondition.all(rows);
        } else {
            // Bound expression traversal before deriving compatibility row views.
            validateCondition(condition);
            var rows = new ArrayList<ItemGroup>();
            var fluids = new ArrayList<FluidGroup>();
            var chemicals = new ArrayList<ChemicalGroup>();
            var energies = new ArrayList<EnergyPort>();
            collect(condition, rows, fluids, chemicals, energies);
            copiedItems = List.copyOf(rows);
            copiedFluids = List.copyOf(fluids);
            copiedChemicals = List.copyOf(chemicals);
            copiedEnergyHatches = List.copyOf(energies);
            resolvedCondition = condition;
        }
        validateCondition(resolvedCondition);
        this.requiredItems = copiedItems;
        this.requiredFluids = copiedFluids;
        this.requiredChemicals = copiedChemicals;
        this.requiredEnergyHatches = copiedEnergyHatches;
        this.condition = resolvedCondition;
    }

    private static void collect(RecipeSearchCondition root, List<ItemGroup> items, List<FluidGroup> fluids, List<ChemicalGroup> chemicals, List<EnergyPort> energyHatches) {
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
                case RecipeSearchCondition.EnergyPort energy -> energyHatches.add(energy.requirement());
                case RecipeSearchCondition.Unsupported ignored -> {
                    // Unsupported leaves have no typed requirement to expose.
                }
            }
        }
    }

    private static void validateCondition(RecipeSearchCondition root) {
        record Visit(RecipeSearchCondition condition, int depth) {}
        var pending = new ArrayDeque<Visit>();
        pending.push(new Visit(root, 1));
        while (!pending.isEmpty()) {
            var visit = pending.pop();
            if (visit.depth() > MAX_CONDITION_DEPTH) {
                throw new IllegalArgumentException("Recipe search condition expression exceeds its bound");
            }
            if (visit.condition() instanceof RecipeSearchCondition.All all) {
                all.conditions().forEach(child -> pending.push(new Visit(child, visit.depth() + 1)));
            } else if (visit.condition() instanceof RecipeSearchCondition.Any any) {
                any.conditions().forEach(child -> pending.push(new Visit(child, visit.depth() + 1)));
            }
        }
    }

    /**
     * Stable hatch presence only; this carries no FE stock, capacity, throughput or
     * payment proof.
     */
    public record EnergyPort(RecipeModifier.Io io, String selector) {

        public EnergyPort {
            Objects.requireNonNull(io, "io");
            Objects.requireNonNull(selector, "selector");
            ResourceSelector.require(selector);
        }
    }

    /**
     * Chemical identity alternatives are coarse anchors; exact amounts remain
     * authoritative later.
     */
    public record ChemicalGroup(String selector, List<ResourceLocation> alternatives) {

        public ChemicalGroup {
            Objects.requireNonNull(selector, "selector");
            ResourceSelector.require(selector);
            alternatives = List.copyOf(Objects.requireNonNull(alternatives, "alternatives").stream().distinct().toList());
            if (alternatives.isEmpty()) {
                throw new IllegalArgumentException("Chemical alternatives must be nonempty and bounded");
            }
        }
    }

    /**
     * Fluid identity alternatives are coarse anchors; components and amount remain
     * authoritative later.
     */
    public record FluidGroup(String selector, List<ResourceLocation> alternatives) {

        public FluidGroup {
            Objects.requireNonNull(selector, "selector");
            ResourceSelector.require(selector);
            alternatives = List.copyOf(Objects.requireNonNull(alternatives, "alternatives").stream().distinct().toList());
            if (alternatives.isEmpty()) {
                throw new IllegalArgumentException("Fluid alternatives must be nonempty and bounded");
            }
        }
    }

    public record ItemGroup(String selector, ItemInputMatcher matcher, boolean captureItemAlias) {

        public ItemGroup(String selector, ItemInputMatcher matcher) {
            this(selector, matcher, false);
        }

        public ItemGroup {
            Objects.requireNonNull(selector, "selector");
            ResourceSelector.require(selector);
            Objects.requireNonNull(matcher, "matcher");
            if (captureItemAlias && !(matcher instanceof ItemInputMatcher.ItemId)) {
                throw new IllegalArgumentException("Only an item-id input can request an item alias");
            }
        }
    }
}
