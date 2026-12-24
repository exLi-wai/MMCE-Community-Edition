package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.MapMaker;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Server-thread compilation and retention for exactly one published generation.
 */
final class ModifiedRecipeCatalogCache {

    private static final int RETAINED_BYTES = 64 * 1024 * 1024;
    private static final int IDLE_TICKS = 200;
    private final Map<ResourceLocation, RecipeModifierTemplate> templates;
    private final boolean durationMultiplier;
    private final MachineRecipeCompiler.Defaults defaults;
    private final Cache<Key, Completed> completed = CacheBuilder.newBuilder().concurrencyLevel(1)
            .maximumWeight(RETAINED_BYTES).weigher((Key key, Completed value) -> value.weight()).build();
    private final Map<Key, RecipeCatalog> live = new MapMaker().weakValues().makeMap();
    private final LinkedHashMap<Key, ModifiedRecipeCatalogCompiler> compiling = new LinkedHashMap<>(16, 0.75F, true);

    ModifiedRecipeCatalogCache(Map<ResourceLocation, RecipeModifierTemplate> templates, boolean durationMultiplier, MachineRecipeCompiler.Defaults defaults) {
        this.templates = templates;
        this.durationMultiplier = durationMultiplier;
        this.defaults = defaults;
    }

    private record Key(ResourceLocation machine, List<RecipeModifier> rules) {

        private Key {
            rules = ModifierSequence.freeze(rules);
        }
    }

    private record Completed(RecipeCatalog catalog, int weight) {

        Optional<RecipeCatalog> resolve(boolean reportFailure) {
            if (catalog == null && reportFailure) {
                throw new UpgradeRecipeCheckHandlers.FailedException();
            }
            return Optional.ofNullable(catalog);
        }
    }

    Optional<RecipeCatalog> lookup(RecipeCatalog base, List<RecipeModifier> rules, long tick, HolderLookup.Provider registries, boolean reportFailure, RecipeCatalogRequest request) {
        if (!base.isCurrent()) {
            return Optional.empty();
        }
        var key = new Key(base.machineId(), rules);
        var cached = completed.getIfPresent(key);
        if (cached != null) {
            return cached.resolve(reportFailure);
        }
        // Running searches compare catalog identity even after weight-based eviction.
        var retained = live.get(key);
        if (retained != null) {
            return Optional.of(retained);
        }
        var compiler = compiling.computeIfAbsent(
                key,
                ignored -> new ModifiedRecipeCatalogCompiler(
                        base,
                        templates,
                        key.rules(),
                        durationMultiplier,
                        base::isCurrent,
                        defaults));
        compiler.advance(tick, registries);
        retireIdle(tick);
        if (!base.isCurrent()) {
            compiling.remove(key, compiler);
            return Optional.empty();
        }
        if (compiler.result() == null && !compiler.failed()) {
            if (request != null) {
                request.await(compiler);
            }
            return Optional.empty();
        }
        compiling.remove(key, compiler);
        if (compiler.result() != null) {
            live.put(key, compiler.result());
        }
        var result = new Completed(compiler.result(), compiler.retainedWeight());
        completed.put(key, result);
        return result.resolve(reportFailure);
    }

    /** One bounded step even when there are no further catalog lookups. */
    void retireIdle(long tick) {
        var oldest = compiling.firstEntry();
        if (oldest == null || tick - oldest.getValue().lastAccess() <= IDLE_TICKS) {
            return;
        }
        if (oldest.getValue().requested()) {
            // A long scheduler round is not idleness. Let other keys reach the head.
            compiling.putLast(oldest.getKey(), oldest.getValue());
        } else {
            compiling.pollFirstEntry();
        }
    }
}
