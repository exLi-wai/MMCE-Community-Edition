package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * Projects independent clauses without materializing products of disjunctions.
 */
public final class RecipeSearchConditionCompiler {

    private RecipeSearchConditionCompiler() {}

    /**
     * Other resources project to TRUE. Each emitted clause is necessary.
     * Non-clausal expressions remain in the original boolean proof.
     */
    public static Optional<List<List<RecipeSearchCondition>>> project(RecipeSearchCondition condition, ResourceType resource) {
        if (condition == null) {
            return Optional.empty();
        }
        try {
            var result = projectNode(condition, resource, 1);
            return Optional.of(result.clauses());
        } catch (UnsupportedCondition ignored) {
            return Optional.empty();
        }
    }

    public static List<List<RecipeSearchCondition>> projectAll(List<RecipeSearchBinding> bindings, ResourceType resource) {
        var clauses = new LinkedHashSet<List<RecipeSearchCondition>>();
        for (var binding : bindings) {
            var projected = project(binding.condition(), resource);
            if (projected.isEmpty()) {
                continue;
            }
            clauses.addAll(projected.orElseThrow());
        }

        return List.copyOf(clauses);
    }

    private static Cnf projectNode(RecipeSearchCondition condition, ResourceType resource, int depth) {
        if (depth > RecipeSearchBinding.MAX_CONDITION_DEPTH) {
            throw new UnsupportedCondition();
        }
        return switch (condition) {
            case RecipeSearchCondition.Item item -> resource == ResourceType.ITEM ? atom(item) : Cnf.TRUE;
            case RecipeSearchCondition.Fluid fluid -> resource == ResourceType.FLUID ? atom(fluid) : Cnf.TRUE;
            case RecipeSearchCondition.Chemical chemical -> resource == ResourceType.CHEMICAL ? atom(chemical) : Cnf.TRUE;
            case RecipeSearchCondition.EnergyPort energy -> resource == ResourceType.ENERGY ? atom(energy) : Cnf.TRUE;
            case RecipeSearchCondition.Unsupported ignored -> throw new UnsupportedCondition();
            case RecipeSearchCondition.All all -> {
                var clauses = new LinkedHashSet<List<RecipeSearchCondition>>();
                for (var child : all.conditions()) {
                    var next = projectNode(child, resource, depth + 1);
                    clauses.addAll(next.clauses());
                }
                yield new Cnf(List.copyOf(clauses));
            }
            case RecipeSearchCondition.Any any -> {
                var alternatives = new LinkedHashSet<RecipeSearchCondition>();
                for (var child : any.conditions()) {
                    var next = projectNode(child, resource, depth + 1);
                    if (next.isTrue()) {
                        yield Cnf.TRUE;
                    }
                    if (next.clauses().size() != 1) {
                        // Distributing OR over conjunctions can be exponential. The catalog
                        // evaluates this exact tree against detached observations instead.
                        throw new UnsupportedCondition();
                    }
                    alternatives.addAll(next.clauses().getFirst());
                }
                yield new Cnf(List.of(List.copyOf(alternatives)));
            }
        };
    }

    private static Cnf atom(RecipeSearchCondition condition) {
        return new Cnf(List.of(List.of(condition)));
    }

    private record Cnf(List<List<RecipeSearchCondition>> clauses) {

        private static final Cnf TRUE = new Cnf(List.of());

        private boolean isTrue() {
            return clauses.isEmpty();
        }
    }

    private static final class UnsupportedCondition extends RuntimeException {

        private UnsupportedCondition() {
            super(null, null, false, false);
        }
    }
}
