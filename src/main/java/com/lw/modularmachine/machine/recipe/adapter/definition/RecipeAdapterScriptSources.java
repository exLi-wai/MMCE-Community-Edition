package com.lw.modularmachine.machine.recipe.adapter.definition;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;

import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Internal, immutable import declarations from one server-script generation.
 */
public final class RecipeAdapterScriptSources {

    public record Snapshot(
                           long scriptGeneration,
                           long revision,
                           Map<ResourceLocation, List<RecipeAdapterImport>> imports) {}

    private static Snapshot current = new Snapshot(0, 0, Map.of());

    private RecipeAdapterScriptSources() {}

    public static synchronized void install(long generation, Map<ResourceLocation, List<RecipeAdapterImport>> imports) {
        if (generation <= current.scriptGeneration()) {
            throw new IllegalStateException("Stale recipe adapter script generation");
        }
        var copied = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
        imports.forEach((machine, entries) -> copied.put(Objects.requireNonNull(machine, "machine"), List.copyOf(entries)));
        var next = Map.copyOf(copied);
        boolean changed = !current.imports().equals(next);
        long revision = changed ? Math.incrementExact(current.revision()) : current.revision();
        current = new Snapshot(generation, revision, next);
    }

    public static synchronized Snapshot snapshot() {
        return current;
    }

    public static synchronized boolean isCurrent(long revision) {
        return current.revision() == revision;
    }

    public static synchronized void clear() {
        boolean changed = !current.imports().isEmpty();
        current = new Snapshot(
                current.scriptGeneration(),
                changed ? Math.incrementExact(current.revision()) : current.revision(),
                Map.of());
    }
}
