package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.structure.StructureService;
import java.util.stream.Collectors;

/**
 * Definition-time channel intent. No live world, recipe registry, or inventory
 * access.
 */
public record FactoryThreadPreset(List<Thread> threads, int maximumExtraThreads) {
  public FactoryThreadPreset(List<Thread> threads) {
    this(threads, -1);
  }
  public record Thread(
      String id,
      ResourceLocation lockedRecipe,
      boolean enabled,
      int priority,
      int parallelLimit,
      Set<ResourceLocation> allowedRecipes,
      boolean core) {
    public Thread(String id, ResourceLocation lockedRecipe, boolean enabled, int priority, int parallelLimit) {
      this(id, lockedRecipe, enabled, priority, parallelLimit, Set.of(), false);
    }

    public Thread {
      allowedRecipes = Set.copyOf(allowedRecipes);
      if (id == null
          || !RecipeExecutionOptions.validThreadName(id)
          || lockedRecipe != null && lockedRecipe.toString().length() > 256
          || priority < FactoryThreadState.MIN_PRIORITY
          || priority > FactoryThreadState.MAX_PRIORITY
          || parallelLimit < 1
          || lockedRecipe != null && core && !allowedRecipes.contains(lockedRecipe)) {
        throw new IllegalArgumentException("Invalid factory thread preset");
      }
    }

    public FactoryThreadState instantiate(ResourceLocation machine) {
      return new FactoryThreadState(
          id,
          machine,
          lockedRecipe,
          enabled,
          priority,
          parallelLimit,
          0,
          FactoryThreadState.State.IDLE,
          FactoryThreadState.Reason.NONE,
          0,
          new UpgradeSnapshot(0, parallelLimit, 1, 1, 1, 1, 1, 1));
    }
  }

  public FactoryThreadPreset {
    threads = List.copyOf(Objects.requireNonNull(threads, "threads"));
    if (maximumExtraThreads < -1
        || maximumExtraThreads >= 0
            && threads.stream().filter(thread -> !thread.core()).count() > maximumExtraThreads) {
      throw new IllegalArgumentException("Too many factory thread presets");
    }
    var ids = new HashSet<String>();
    for (var thread : threads) {
      if (!ids.add(thread.id())) {
        throw new IllegalArgumentException("Duplicate factory preset thread: " + thread.id());
      }
    }
  }

  public static FactoryThreadPreset defaults() {
    return new FactoryThreadPreset(List.of(new Thread("main", null, true, 0, 1)));
  }

  public List<FactoryThreadState> instantiate(ResourceLocation machine) {
    Objects.requireNonNull(machine, "machine");

    return threads.stream().map(thread -> thread.instantiate(machine)).toList();
  }

  /** Definition-owned core allowlists intersect user locks at every new start. */
  public static Set<String> allowedRecipes(ResourceLocation machine, String threadId, ResourceLocation lockedRecipe) {
    var preset = corePreset(machine, threadId);
    if (preset == null) {
      return lockedRecipe == null ? null : Set.of(lockedRecipe.toString());
    }
    if (lockedRecipe != null) {
      return preset.allowedRecipes().contains(lockedRecipe) ? Set.of(lockedRecipe.toString()) : Set.of();
    }
    return preset.allowedRecipes().stream().map(ResourceLocation::toString).collect(Collectors.toUnmodifiableSet());
  }

  public static boolean accepts(ResourceLocation machine, String threadId, ResourceLocation recipe) {
    var preset = corePreset(machine, threadId);
    return preset == null || preset.allowedRecipes().contains(recipe);
  }

  private static Thread corePreset(ResourceLocation machine, String threadId) {
    var definition = StructureService.definition(machine);
    if (definition != null) {
      for (var thread : definition.factoryPreset().threads()) {
        if (thread.core() && thread.id().equals(threadId)) {
          return thread;
        }
      }
    }
    return null;
  }

  public boolean isCore(String threadId) {
    return threads.stream().anyMatch(thread -> thread.core() && thread.id().equals(threadId));
  }

  /**
   * Checks new starts only. Explicit extra-thread quotas cannot borrow unused
   * core slots, while native total quotas retain their shared-slot semantics.
   * Occupied IDs include both paid batches and in-flight starts.
   */
  public boolean startAllowed(String threadId, List<FactoryThreadState> configured, Set<String> occupied, int maximumTotalThreads) {
    var coreIds = threads.stream().filter(Thread::core).map(Thread::id).collect(Collectors.toUnmodifiableSet());
    boolean separate = maximumExtraThreads >= 0;
    boolean core = coreIds.contains(threadId);
    int limit = maximumTotalThreads;
    if (separate) {
      limit = core ? coreIds.size() : maximumExtraThreads;
    }
    int index = 0;
    boolean available = false;
    for (var thread : configured) {
      if (separate && coreIds.contains(thread.threadId()) != core) {
        continue;
      }
      if (thread.threadId().equals(threadId)) {
        available = index < limit;
        break;
      }
      index++;
    }
    if (!available) {
      return false;
    }
    int occupiedSlots = 0;
    for (String other : occupied) {
      if (!other.equals(threadId) && (!separate || coreIds.contains(other) == core)) {
        occupiedSlots++;
      }
    }

    return occupiedSlots < limit;
  }

}
