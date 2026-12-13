package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/** Compiles positive boolean necessary-input expressions into bounded per-resource CNF. */
public final class RecipeSearchConditionCompiler {
  private static final int MAX_CLAUSES = 256;
  private static final int MAX_LITERALS = 65_536;

  private RecipeSearchConditionCompiler() {
  }

  /**
   * Projects other resource leaves to TRUE, then converts the result to CNF.
   * This weakens the proof: a true extension condition always implies each
   * projected condition. A bound or unknown-node failure means no exclusion
   * proof for this resource.
   */
  public static Optional<List<List<RecipeSearchCondition>>> project(RecipeSearchCondition condition, ResourceType resource) {
    try {
      var result = projectNode(condition, resource, 1);
      if (result.clauses().size() > MAX_CLAUSES || result.literalCount() > MAX_LITERALS) {
        return Optional.empty();
      }
      return Optional.of(result.clauses());
    } catch (UnsupportedCondition ignored) {
      return Optional.empty();
    }
  }

  /**
   * Independent sound extensions are conjunctive. Project them separately so
   * one unsupported or oversized proof cannot erase another extension's safe
   * conditions. Once the catalog bound is reached, retaining only the already
   * compiled clauses weakens the proof without rejecting a legal recipe.
   */
  public static List<List<RecipeSearchCondition>> projectAll(List<RecipeSearchBinding> bindings, ResourceType resource) {
    var clauses = new LinkedHashSet<List<RecipeSearchCondition>>();
    int literals = 0;
    for (var binding : bindings) {
      var projected = project(binding.condition(), resource);
      if (projected.isEmpty()) {
        continue;
      }
      for (var clause : projected.orElseThrow()) {
        if (clauses.contains(clause)) {
          continue;
        }
        if (clauses.size() == MAX_CLAUSES || clause.size() > MAX_LITERALS - literals) {
          return List.copyOf(clauses);
        }
        clauses.add(clause);
        literals += clause.size();
      }
    }

    return List.copyOf(clauses);
  }

  private static Cnf projectNode(RecipeSearchCondition condition, ResourceType resource, int depth) {
    if (depth > RecipeSearchBinding.MAX_CONDITION_DEPTH) {
      throw new UnsupportedCondition();
    }
    if (condition instanceof RecipeSearchCondition.Item item) {
      return resource == ResourceType.ITEM ? atom(item) : Cnf.TRUE;
    }
    if (condition instanceof RecipeSearchCondition.Fluid fluid) {
      return resource == ResourceType.FLUID ? atom(fluid) : Cnf.TRUE;
    }
    if (condition instanceof RecipeSearchCondition.Chemical chemical) {
      return resource == ResourceType.CHEMICAL ? atom(chemical) : Cnf.TRUE;
    }
    if (condition instanceof RecipeSearchCondition.EnergyPort energy) {
      return resource == ResourceType.ENERGY ? atom(energy) : Cnf.TRUE;
    }
    if (condition instanceof RecipeSearchCondition.Unsupported) {
      throw new UnsupportedCondition();
    }
    if (condition instanceof RecipeSearchCondition.All all) {
      var clauses = new LinkedHashSet<List<RecipeSearchCondition>>();
      int literals = 0;
      for (var child : all.conditions()) {
        var next = projectNode(child, resource, depth + 1);
        for (var clause : next.clauses()) {
          if (clauses.add(clause)) {
            literals = Math.addExact(literals, clause.size());
          }
        }
        if (clauses.size() > MAX_CLAUSES || literals > MAX_LITERALS) {
          throw new UnsupportedCondition();
        }
      }
      return new Cnf(List.copyOf(clauses), literals);
    }
    if (condition instanceof RecipeSearchCondition.Any any) {
      Cnf combined = null;
      for (var child : any.conditions()) {
        var next = projectNode(child, resource, depth + 1);
        if (next.isTrue()) {
          return Cnf.TRUE;
        }
        combined = combined == null ? next : or(combined, next);
      }
      return combined == null ? Cnf.TRUE : combined;
    }
    throw new UnsupportedCondition();
  }

  private static Cnf atom(RecipeSearchCondition condition) {
    return new Cnf(List.of(List.of(condition)), 1);
  }

  /** Distributes OR over AND, bounded to prevent exponential index expansion. */
  private static Cnf or(Cnf left, Cnf right) {
    long clauseCount = (long) left.clauses().size() * right.clauses().size();
    if (clauseCount > MAX_CLAUSES) {
      throw new UnsupportedCondition();
    }
    var result = new ArrayList<List<RecipeSearchCondition>>((int) clauseCount);
    int literals = 0;
    for (var leftClause : left.clauses()) {
      for (var rightClause : right.clauses()) {
        var merged = new LinkedHashSet<RecipeSearchCondition>(leftClause);
        merged.addAll(rightClause);
        literals = Math.addExact(literals, merged.size());
        if (literals > MAX_LITERALS) {
          throw new UnsupportedCondition();
        }
        result.add(List.copyOf(merged));
      }
    }
    return new Cnf(List.copyOf(result), literals);
  }

  private record Cnf(List<List<RecipeSearchCondition>> clauses, int literalCount) {
    private static final Cnf TRUE = new Cnf(List.of(), 0);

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
