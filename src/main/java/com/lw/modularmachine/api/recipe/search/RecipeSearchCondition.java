package com.lw.modularmachine.api.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded, immutable boolean expression describing necessary recipe inputs.
 *
 * <p>
 * AND/OR nodes combine per-row conditions. Typed resource leaves remain coarse
 * presence/identity proofs; exact amounts, callbacks and payment are checked by
 * the authoritative preparation path.
 * </p>
 */
public sealed interface RecipeSearchCondition permits RecipeSearchCondition.All, RecipeSearchCondition.Any,
                                              RecipeSearchCondition.Item, RecipeSearchCondition.Fluid, RecipeSearchCondition.Chemical,
                                              RecipeSearchCondition.EnergyPort, RecipeSearchCondition.Unsupported {

    static RecipeSearchCondition all(List<RecipeSearchCondition> conditions) {
        return new All(conditions);
    }

    static RecipeSearchCondition any(List<RecipeSearchCondition> conditions) {
        return new Any(conditions);
    }

    /** Every child condition is necessary. An empty conjunction is neutral. */
    record All(List<RecipeSearchCondition> conditions) implements RecipeSearchCondition {

        public All {
            conditions = bounded(conditions, true);
        }
    }

    /**
     * At least one child condition is necessary. Empty disjunctions are rejected.
     */
    record Any(List<RecipeSearchCondition> conditions) implements RecipeSearchCondition {

        public Any {
            conditions = bounded(conditions, false);
            if (conditions.isEmpty()) {
                throw new IllegalArgumentException("Recipe search OR conditions cannot be empty");
            }
        }
    }

    record Item(RecipeSearchBinding.ItemGroup requirement) implements RecipeSearchCondition {

        public Item {
            Objects.requireNonNull(requirement, "requirement");
        }
    }

    record Fluid(RecipeSearchBinding.FluidGroup requirement) implements RecipeSearchCondition {

        public Fluid {
            Objects.requireNonNull(requirement, "requirement");
        }
    }

    record Chemical(RecipeSearchBinding.ChemicalGroup requirement) implements RecipeSearchCondition {

        public Chemical {
            Objects.requireNonNull(requirement, "requirement");
        }
    }

    record EnergyPort(RecipeSearchBinding.EnergyPort requirement) implements RecipeSearchCondition {

        public EnergyPort {
            Objects.requireNonNull(requirement, "requirement");
        }
    }

    /**
     * Explicit fail-closed node for extensions whose proof language is not
     * understood by this compiler generation. It never excludes a recipe.
     */
    record Unsupported(Set<ResourceType> resources) implements RecipeSearchCondition {

        public Unsupported {
            resources = Set.copyOf(Objects.requireNonNull(resources, "resources"));
            if (resources.isEmpty()) {
                throw new IllegalArgumentException("Unsupported recipe condition needs nonempty resource domains");
            }
        }
    }

    private static List<RecipeSearchCondition> bounded(List<RecipeSearchCondition> conditions, boolean allowEmpty) {
        var copy = List.copyOf(Objects.requireNonNull(conditions, "conditions"));
        if (!allowEmpty && copy.isEmpty()) {
            throw new IllegalArgumentException("Recipe search disjunction requires alternatives");
        }
        return copy;
    }
}
