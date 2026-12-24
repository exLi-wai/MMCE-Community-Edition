package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers.DerivedRecipe;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers.Source;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Internal recipe-reload capture; functions are installed only with a
 * successfully staged catalog.
 */
public final class RecipeScriptCallbacks {

    // Identity keeps duplicate imports with different functions independent until
    // their machine dependencies have been checked. Cleared on the next script
    // load.
    private static final Map<RecipeAdapterImport, AdapterBindings> ADAPTERS = new IdentityHashMap<>();
    private static long generation;
    private static boolean capturing;
    private static boolean initialized;

    /** All inline functions from a single recipe declaration. */
    public record Bindings(
                           Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers,
                           Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers,
                           Map<ResourceLocation, RecipeItemCallbacks.InputModifier> inputModifiers,
                           List<RecipeDeclaredObservers.Handler> lifecycle,
                           List<RecipePreparationHandlers.Handler> preparation) {

        public static final Bindings EMPTY = new Bindings(Map.of(), Map.of(), Map.of(), List.of(), List.of());

        public Bindings {
            checkers = Map.copyOf(checkers);
            modifiers = Map.copyOf(modifiers);
            inputModifiers = Map.copyOf(inputModifiers);
            lifecycle = List.copyOf(lifecycle);
            preparation = List.copyOf(preparation);
            checkers.keySet().forEach(RecipeScriptCallbacks::requireScriptId);
            modifiers.keySet().forEach(RecipeScriptCallbacks::requireScriptId);
            inputModifiers.keySet().forEach(RecipeScriptCallbacks::requireScriptId);
            lifecycle.forEach(handler -> requireScriptId(handler.id()));
            preparation.forEach(handler -> requireScriptId(handler.id()));
        }
    }

    public record AdapterBindings(Bindings items, Map<ResourceLocation, RecipePreparationEvents.Handler> preparation) {

        private static final AdapterBindings EMPTY = new AdapterBindings(Bindings.EMPTY, Map.of());

        public AdapterBindings {
            Objects.requireNonNull(items);
            preparation = Map.copyOf(preparation);
            preparation.keySet().forEach(RecipeScriptCallbacks::requireScriptId);
        }
    }

    public record Snapshot(
                           long generation,
                           boolean active,
                           Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers,
                           Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers,
                           Map<ResourceLocation, RecipeItemCallbacks.InputModifier> inputModifiers,
                           List<RecipeDeclaredObservers.Handler> lifecycle,
                           List<RecipePreparationHandlers.Handler> preparation) {

        public Snapshot {
            checkers = Map.copyOf(checkers);
            modifiers = Map.copyOf(modifiers);
            inputModifiers = Map.copyOf(inputModifiers);
            lifecycle = List.copyOf(lifecycle);
            preparation = List.copyOf(preparation);
            checkers.keySet().forEach(RecipeScriptCallbacks::requireScriptId);
            modifiers.keySet().forEach(RecipeScriptCallbacks::requireScriptId);
            inputModifiers.keySet().forEach(RecipeScriptCallbacks::requireScriptId);
            lifecycle.forEach(handler -> requireScriptId(handler.id()));
            preparation.forEach(handler -> requireScriptId(handler.id()));
        }
    }

    private RecipeScriptCallbacks() {}

    static synchronized long begin() {
        generation = Math.incrementExact(generation);
        initialized = true;
        capturing = true;
        return generation;
    }

    public static synchronized void beginAdapters() {
        generation = Math.incrementExact(generation);
        initialized = true;
        capturing = false;
        ADAPTERS.clear();
    }

    public static synchronized void captureAdapter(RecipeAdapterImport settings, AdapterBindings bindings) {
        ADAPTERS.put(settings, bindings);
    }

    static synchronized Selection select(long callbackGeneration) {
        requireGeneration(callbackGeneration);
        return new Selection(callbackGeneration, generation, initialized, new IdentityHashMap<>(ADAPTERS));
    }

    private static void requireGeneration(long callbackGeneration) {
        if (callbackGeneration != RecipeScriptSources.NO_CALLBACK_GENERATION && (callbackGeneration != generation || !capturing)) {
            throw new IllegalStateException("Recipe item callback capture changed before catalog staging");
        }
    }

    private static void requireScriptId(ResourceLocation id) {
        if (!id.getNamespace().equals("kubejs") || id.toString().length() > 256) {
            throw new IllegalArgumentException("KubeJS item callbacks require bounded kubejs IDs");
        }
    }

    /**
     * Private to a prospective catalog. No changes reach the installed functions
     * until publication.
     */
    static final class Selection {

        private final long capture;
        private final long revision;
        private final boolean active;
        private final Map<RecipeAdapterImport, AdapterBindings> adapters;
        private final Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers = new LinkedHashMap<>();
        private final Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers = new LinkedHashMap<>();
        private final Map<ResourceLocation, RecipeItemCallbacks.InputModifier> inputModifiers = new LinkedHashMap<>();
        private final List<RecipeDeclaredObservers.Handler> lifecycle = new ArrayList<>();
        private final Map<Source, List<RecipePreparationHandlers.Handler>> preparation = new LinkedHashMap<>();

        private Selection(long capture, long revision, boolean active, Map<RecipeAdapterImport, AdapterBindings> adapters) {
            this.capture = capture;
            this.revision = revision;
            this.active = active;
            this.adapters = adapters;
        }

        void accept(ResourceLocation id, MachineRecipeDeclaration source, Bindings bindings) {
            var target = new Source(source.machineId(), id);
            for (var handler : bindings.lifecycle()) {
                if (!target.machine().equals(handler.machine()) || !id.equals(handler.recipe()) || handler.type() == null || handler.listener() == null) {
                    throw new IllegalArgumentException("Invalid inline recipe observer " + handler.id());
                }
            }
            for (var handler : bindings.preparation()) {
                if (!target.machine().equals(handler.machine()) || !id.equals(handler.recipe()) || handler.type() == null || handler.callback() == null) {
                    throw new IllegalArgumentException("Invalid inline preparation handler " + handler.id());
                }
            }
            acceptItems(source, bindings);
            lifecycle.addAll(bindings.lifecycle());
            if (!bindings.preparation().isEmpty()) {
                preparation.put(target, bindings.preparation());
            }
        }

        void acceptDerived(MachineRecipeDeclaration declaration, RecipeAdapterImport settings, DerivedRecipe derived) {
            var bindings = adapters.getOrDefault(settings, AdapterBindings.EMPTY);
            var target = derived.target();
            var additions = new LinkedHashSet<RecipePreparationHandlers.Handler>();
            for (var inherited : derived.source().map(source -> preparation.getOrDefault(source, List.of()))
                    .orElse(List.of())) {
                additions.add(
                        new RecipePreparationHandlers.Handler(
                                inherited.id(),
                                target.machine(),
                                target.recipe(),
                                inherited.type(),
                                inherited.factoryOnly(),
                                inherited.callback()));
            }
            for (var binding : derived.bindings()) {
                var callback = bindings.preparation().get(binding.id());
                if (callback == null) {
                    throw new IllegalArgumentException("Missing adapter preparation callback " + binding.id());
                }
                additions.add(
                        new RecipePreparationHandlers.Handler(
                                binding.id(),
                                target.machine(),
                                target.recipe(),
                                binding.type(),
                                binding.factoryOnly(),
                                callback));
            }
            acceptItems(declaration, bindings.items());
            if (!additions.isEmpty()) {
                preparation.put(target, List.copyOf(additions));
            }
        }

        private void acceptItems(MachineRecipeDeclaration source, Bindings bindings) {
            if (bindings.checkers().isEmpty() && bindings.modifiers().isEmpty() && bindings.inputModifiers().isEmpty()) {
                return;
            }
            // Only IDs backed by this exact submission can contribute script functions.
            // Explicit Java IDs continue to be resolved by the runtime registries.
            var checks = new LinkedHashSet<ResourceLocation>();
            var edits = new LinkedHashSet<ResourceLocation>();
            var inputs = new LinkedHashSet<ResourceLocation>();
            for (var row : source.scriptOptions().itemCallbacks()) {
                row.checker().ifPresent(checks::add);
                edits.addAll(row.modifiers());
                if (row.io() == RecipeModifier.Io.INPUT) {
                    inputs.addAll(row.modifiers());
                }
            }
            for (var groups : List.of(source.ingredientArrays().inputs(), source.ingredientArrays().randomOutputs())) {
                for (var group : groups) {
                    for (var choice : group.alternatives()) {
                        choice.checker().ifPresent(checks::add);
                        edits.addAll(choice.modifiers());
                        if (groups == source.ingredientArrays().inputs()) {
                            inputs.addAll(choice.modifiers());
                        }
                    }
                }
            }
            validateItems(checkers, bindings.checkers(), checks);
            validateItems(modifiers, bindings.modifiers(), edits);
            validateItems(inputModifiers, bindings.inputModifiers(), inputs);
            checkers.putAll(bindings.checkers());
            modifiers.putAll(bindings.modifiers());
            inputModifiers.putAll(bindings.inputModifiers());
        }

        private static <T> void validateItems(Map<ResourceLocation, T> accepted, Map<ResourceLocation, T> additions, Set<ResourceLocation> referenced) {
            additions.forEach((id, callback) -> {
                if (!referenced.contains(id)) {
                    throw new IllegalArgumentException("Unbound inline item callback " + id);
                }
                if (accepted.containsKey(id) && accepted.get(id) != callback) {
                    throw new IllegalArgumentException("Conflicting inline item callback " + id);
                }
            });
        }

        Snapshot snapshot() {
            synchronized (RecipeScriptCallbacks.class) {
                requireGeneration(capture);
                if (revision != generation) {
                    throw new IllegalStateException("Recipe callback generation changed during catalog staging");
                }
            }
            return new Snapshot(
                    revision,
                    active,
                    checkers,
                    modifiers,
                    inputModifiers,
                    lifecycle,
                    preparation.values().stream().flatMap(List::stream).toList());
        }
    }

    public static synchronized boolean isCurrent(Snapshot snapshot) {
        return snapshot.generation() == generation;
    }

    public static synchronized void install(Snapshot snapshot) {
        if (!isCurrent(snapshot)) {
            throw new IllegalStateException("Recipe item callback capture changed before catalog publication");
        }
        if (snapshot.active()) {
            RecipeItemCallbackService.installScriptCallbacks(
                    snapshot.generation(),
                    snapshot.checkers(),
                    snapshot.modifiers(),
                    snapshot.inputModifiers());
            RecipeDeclaredObservers.install(snapshot.lifecycle());
            RecipePreparationHandlers.install(snapshot.preparation());
        }
    }

    public static synchronized void end(long callbackGeneration) {
        if (callbackGeneration == generation) {
            capturing = false;
        }
    }

    /**
     * Drops declarations between servers; staged snapshots from the old server
     * become stale.
     */
    public static synchronized void reset() {
        generation = Math.incrementExact(generation);
        initialized = false;
        capturing = false;
        ADAPTERS.clear();
        RecipePreparationHandlers.install(List.of());
    }
}
