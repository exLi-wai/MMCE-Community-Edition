package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongFunction;

/** Internal declarations scoped to one prospective recipe manager. */
public final class RecipeScriptSources {

    public static final long NO_CALLBACK_GENERATION = 0;

    /**
     * A submission owns its functions, even when another submission has the same ID
     * and value.
     */
    public record Candidate(
                            ResourceLocation id,
                            MachineRecipeDeclaration source,
                            RecipeScriptCallbacks.Bindings bindings) {

        public Candidate {
            Objects.requireNonNull(id);
            Objects.requireNonNull(source);
            Objects.requireNonNull(bindings);
        }
    }

    public record Snapshot(List<Candidate> declarations, long callbackGeneration) {

        private static final Snapshot EMPTY = new Snapshot(List.of(), NO_CALLBACK_GENERATION);

        public Snapshot {
            declarations = List.copyOf(declarations);
        }
    }

    private record Capture(LongFunction<Snapshot> source, long callbackGeneration, Runnable release) {

        void close() {
            release.run();
            RecipeScriptCallbacks.end(callbackGeneration);
        }
    }

    private static final Map<RecipeManager, Capture> CAPTURED = new IdentityHashMap<>();

    private RecipeScriptSources() {}

    /**
     * Called by the platform recipe hook; no snapshot is taken before its recipe
     * event.
     */
    public static synchronized void capture(RecipeManager manager, LongFunction<Snapshot> source, Runnable release) {
        Objects.requireNonNull(manager, "manager");
        Objects.requireNonNull(source, "source");
        var previous = CAPTURED
                .put(manager, new Capture(source, RecipeScriptCallbacks.begin(), Objects.requireNonNull(release)));
        if (previous != null) {
            previous.close();
        }
    }

    public static Snapshot snapshot(RecipeManager manager) {
        Capture current;
        synchronized (RecipeScriptSources.class) {
            current = CAPTURED.get(manager);
        }
        return current == null ? Snapshot.EMPTY : current.source().apply(current.callbackGeneration());
    }

    /**
     * Ends this manager's capture while retaining its staged callback values.
     */
    public static synchronized void clear(RecipeManager manager) {
        var current = CAPTURED.remove(manager);
        if (current != null) {
            current.close();
        }
    }

    public static synchronized void clear() {
        CAPTURED.values().forEach(Capture::close);
        CAPTURED.clear();
    }
}
