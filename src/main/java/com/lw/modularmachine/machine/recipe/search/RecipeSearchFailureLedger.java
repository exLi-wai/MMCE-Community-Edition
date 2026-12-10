package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.PortKind;
import com.lw.modularmachine.machine.recipe.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.RecipeExecutionTicket;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Server-owned negative candidate proofs. A proof is only a hint for the next
 * search; it never authorizes payment or suppresses the final transaction
 * recheck.
 */
final class RecipeSearchFailureLedger {
  enum Dependency {
    ITEM,
    FLUID,
    CHEMICAL,
    ENERGY,
    OUTPUT,
    ENVIRONMENT,
    CONTEXT
  }

  enum Reason {
    INPUT,
    OUTPUT,
    ENVIRONMENT,
    CONTEXT
  }

  record Observation(
      Map<Dependency, Long> revisions,
      Map<ItemResourceKey, Long> items,
      List<String> outputs,
      long gameTime,
      float rain,
      float thunder,
      long contextRevision) {
    Observation {
      revisions = Map.copyOf(revisions);
      items = Map.copyOf(items);
      outputs = List.copyOf(outputs);
    }

    static Observation capture(RecipeExecutionTicket ticket, ResourceSnapshot<ItemResourceKey> snapshot) {
      var revisions = new java.util.EnumMap<Dependency, Long>(Dependency.class);
      for (var port : ticket.ports()) {
        var dependency = switch (port.kind()) {
          case ITEM_INPUT, ITEM_OUTPUT -> Dependency.ITEM;
          case FLUID_INPUT, FLUID_OUTPUT -> Dependency.FLUID;
          case CHEMICAL_INPUT, CHEMICAL_OUTPUT -> Dependency.CHEMICAL;
          case ENERGY_INPUT, ENERGY_OUTPUT -> Dependency.ENERGY;
          default -> null;
        };
        if (dependency != null) {
          revisions.merge(dependency, port.revision(), Math::max);
        }
      }
      var outputs = snapshot.outputs().stream()
          .map(slot -> String.valueOf(slot.key()) + ":" + slot.count() + ":" + slot.capacity())
          .toList();
      long context = Objects.hash(ticket.generation(), ticket.definitionEpoch(), ticket.structureRevision());
      var level = ticket.level();
      return new Observation(
          revisions,
          snapshot.inputs(),
          outputs,
          level.getGameTime(),
          level.getRainLevel(1),
          level.getThunderLevel(1),
          context);
    }
  }

  private record Failure(
      String recipeId,
      EnumSet<Reason> reasons,
      EnumSet<Dependency> dependencies,
      Set<ItemResourceKey> itemKeys,
      Observation observation) {
    private Failure {
      reasons = reasons.isEmpty() ? EnumSet.of(Reason.CONTEXT) : EnumSet.copyOf(reasons);
      dependencies = dependencies.isEmpty() ? EnumSet.of(Dependency.CONTEXT) : EnumSet.copyOf(dependencies);
      itemKeys = Set.copyOf(itemKeys);
    }

    private boolean affected(Observation current) {
      if (dependencies.contains(Dependency.CONTEXT) && observation.contextRevision() != current.contextRevision()) {
        return true;
      }
      if (dependencies.contains(Dependency.ENVIRONMENT)
          && (observation.gameTime() != current.gameTime()
              || Float.compare(observation.rain(), current.rain()) != 0
              || Float.compare(observation.thunder(), current.thunder()) != 0)) {
        return true;
      }
      if (dependencies.contains(Dependency.OUTPUT) && !observation.outputs().equals(current.outputs())) {
        return true;
      }
      for (var dependency : List.of(Dependency.FLUID, Dependency.CHEMICAL, Dependency.ENERGY)) {
        if (dependencies.contains(dependency)
            && !Objects.equals(observation.revisions().get(dependency), current.revisions().get(dependency))) {
          return true;
        }
      }
      if (dependencies.contains(Dependency.ITEM)) {
        for (var key : itemKeys) {
          if (!Objects.equals(observation.items().getOrDefault(key, 0L), current.items().getOrDefault(key, 0L))) {
            return true;
          }
        }
      }
      return false;
    }
  }

  private final Int2ObjectMap<Failure> failures = new Int2ObjectOpenHashMap<>();

  RecipeSearchFailureLedger copy() {
    var copy = new RecipeSearchFailureLedger();
    copy.failures.putAll(failures);
    return copy;
  }

  void record(int rank, String recipeId, EnumSet<Reason> reasons, EnumSet<Dependency> dependencies, Set<ItemResourceKey> itemKeys, Observation observation) {
    if (rank < 0 || recipeId == null || observation == null) {
      return;
    }
    var previous = failures.get(rank);
    if (previous == null || !previous.recipeId().equals(recipeId)) {
      failures.put(rank, new Failure(recipeId, reasons, dependencies, itemKeys, observation));
      return;
    }
    var mergedReasons = EnumSet.copyOf(previous.reasons());
    mergedReasons.addAll(reasons);
    var mergedDependencies = EnumSet.copyOf(previous.dependencies());
    mergedDependencies.addAll(dependencies);
    var mergedKeys = new ObjectOpenHashSet<ItemResourceKey>(previous.itemKeys());
    mergedKeys.addAll(itemKeys);
    failures.put(rank, new Failure(recipeId, mergedReasons, mergedDependencies, mergedKeys, observation));
  }

  void recordInput(int rank, RecipeCandidate<ItemResourceKey> candidate, Observation observation) {
    var keys = new ObjectOpenHashSet<ItemResourceKey>();
    candidate.inputs().forEach(input -> keys.add(input.key()));
    record(rank, candidate.id(), EnumSet.of(Reason.INPUT), EnumSet.of(Dependency.ITEM), keys, observation);
  }

  void recordOutput(int rank, RecipeCandidate<ItemResourceKey> candidate, Observation observation) {
    record(rank, candidate.id(), EnumSet.of(Reason.OUTPUT), EnumSet.of(Dependency.OUTPUT), Set.of(), observation);
  }

  void recordContext(int rank, String recipeId, Observation observation) {
    record(rank, recipeId, EnumSet.of(Reason.CONTEXT), EnumSet.of(Dependency.CONTEXT), Set.of(), observation);
  }

  void recordEnvironment(int rank, String recipeId, Observation observation) {
    record(rank, recipeId, EnumSet.of(Reason.ENVIRONMENT), EnumSet.of(Dependency.ENVIRONMENT), Set.of(), observation);
  }

  BitSet affectedRanks(Observation current) {
    var affected = new BitSet();
    failures.int2ObjectEntrySet().forEach(entry -> {
      if (entry.getValue().affected(current)) {
        affected.set(entry.getIntKey());
      }
    });
    return affected;
  }

  boolean isEmpty() {
    return failures.isEmpty();
  }
}
