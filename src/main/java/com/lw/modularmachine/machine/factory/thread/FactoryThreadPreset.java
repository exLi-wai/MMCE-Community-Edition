package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.resources.ResourceLocation;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Definition-time channel intent. No live world, recipe registry, or inventory
 * access.
 */
public final class FactoryThreadPreset {

    /**
     * An omitted ceiling follows the machine's actual capacity, including upgrades.
     */
    public static final int UNLIMITED_PARALLELISM = Integer.MAX_VALUE;
    private static final UpgradeSnapshot INITIAL = UpgradeSnapshot.identity(0);
    private final List<Thread> threads;
    private final int maximumExtraThreads;
    private final Map<String, Thread> cores;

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
            if (id == null || !RecipeExecutionOptions.validThreadName(id) || lockedRecipe != null && !RecipeExecutionOptions.validRecipeId(lockedRecipe) || !core && !allowedRecipes.isEmpty() || !allowedRecipes.stream().allMatch(RecipeExecutionOptions::validRecipeId) || priority < FactoryThreadState.MIN_PRIORITY || priority > FactoryThreadState.MAX_PRIORITY || parallelLimit < 1 || lockedRecipe != null && core && !allowedRecipes.contains(lockedRecipe)) {
                throw new IllegalArgumentException("Invalid factory thread preset");
            }
        }

        public FactoryThreadState instantiate(ResourceLocation machine) {
            return instantiate(machine, null);
        }

        // A reset or card edits intent only. The target owns its installed sources.
        FactoryThreadState instantiate(ResourceLocation machine, FactoryThreadState target) {
            var source = target == null ? INITIAL : target.upgradeSnapshot();
            return new FactoryThreadState(
                    id,
                    machine,
                    lockedRecipe,
                    enabled,
                    priority,
                    parallelLimit,
                    source.revision(),
                    FactoryThreadState.State.IDLE,
                    FactoryThreadState.Reason.NONE,
                    0,
                    source,
                    target != null && target.upgradeActive());
        }
    }

    public FactoryThreadPreset(List<Thread> threads, int maximumExtraThreads) {
        this.threads = List.copyOf(threads);
        this.maximumExtraThreads = maximumExtraThreads;
        var ids = new HashSet<String>();
        var index = new LinkedHashMap<String, Thread>();
        for (var thread : this.threads) {
            if (!ids.add(thread.id())) {
                throw new IllegalArgumentException("Duplicate factory preset thread: " + thread.id());
            }
            if (thread.core()) {
                index.put(thread.id(), thread);
            }
        }
        if (maximumExtraThreads < -1 || maximumExtraThreads >= 0 && this.threads.size() - index.size() > maximumExtraThreads) {
            throw new IllegalArgumentException("Too many factory thread presets");
        }
        cores = Collections.unmodifiableMap(index);
    }

    public List<Thread> threads() {
        return threads;
    }

    public int maximumExtraThreads() {
        return maximumExtraThreads;
    }

    public Collection<Thread> cores() {
        return cores.values();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof FactoryThreadPreset preset && maximumExtraThreads == preset.maximumExtraThreads && threads.equals(preset.threads);
    }

    @Override
    public int hashCode() {
        return 31 * threads.hashCode() + Integer.hashCode(maximumExtraThreads);
    }

    public static FactoryThreadPreset defaults() {
        return new FactoryThreadPreset(List.of(new Thread("main", null, true, 0, UNLIMITED_PARALLELISM)));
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
        return definition == null ? null : definition.factoryPreset().cores.get(threadId);
    }

    public boolean isCore(String threadId) {
        return cores.containsKey(threadId);
    }

    /**
     * Static eligibility only. Occupancy and running state are validated
     * separately.
     */
    public enum LockStatus {

        ALLOWED(null),
        UNAVAILABLE(null),
        INVALID_ID(FactoryThreadState.Reason.LOCKED_RECIPE_INVALID_ID),
        MISSING(FactoryThreadState.Reason.LOCKED_RECIPE_MISSING),
        WRONG_MACHINE(FactoryThreadState.Reason.LOCKED_RECIPE_WRONG_MACHINE),
        CORE_DISALLOWED(FactoryThreadState.Reason.LOCKED_RECIPE_CORE_DISALLOWED),
        WRONG_THREAD(FactoryThreadState.Reason.LOCKED_RECIPE_WRONG_THREAD);

        private final FactoryThreadState.Reason reason;

        LockStatus(FactoryThreadState.Reason reason) {
            this.reason = reason;
        }

        public FactoryThreadState.Reason reason() {
            return reason;
        }
    }

    public static LockStatus lockStatus(ResourceLocation machine, String threadId, ResourceLocation id, RecipeExecutionOptions options) {
        if (!RecipeExecutionOptions.validRecipeId(id)) {
            return LockStatus.INVALID_ID;
        }
        if (!accepts(machine, threadId, id)) {
            return LockStatus.CORE_DISALLOWED;
        }
        return options.accepts(threadId) ? LockStatus.ALLOWED : LockStatus.WRONG_THREAD;
    }
}
