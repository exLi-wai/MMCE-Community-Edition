package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.resources.ResourceLocation;

/**
 * Internal recipe-reload capture; functions are installed only with a
 * successfully staged catalog.
 */
public final class RecipeScriptCallbacks {
  private record Declaration(ResourceLocation id, JsonObject source, Bindings bindings) {
  }

  private static final List<Declaration> INLINE = new ArrayList<>();
  private static final Map<ResourceLocation, RecipeItemCallbacks.Checker> ADAPTER_CHECKERS = new LinkedHashMap<>();
  private static final Map<ResourceLocation, RecipeItemCallbacks.Modifier> ADAPTER_MODIFIERS = new LinkedHashMap<>();
  private static final Map<ResourceLocation, RecipeItemCallbacks.InputModifier> ADAPTER_INPUT_MODIFIERS = new LinkedHashMap<>();
  private static final Map<ResourceLocation, RecipePreparationEvents.Handler> ADAPTER_PREPARATION = new LinkedHashMap<>();
  private static long generation;
  private static Function<ResourceLocation, JsonElement> selectedDeclaration;
  private static boolean initialized;

  /** All inline functions from a single recipe declaration. */
  public record Bindings(
      Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers,
      Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers,
      Map<ResourceLocation, RecipeItemCallbacks.InputModifier> inputModifiers,
      List<RecipeDeclaredObservers.Handler> lifecycle,
      List<RecipePreparationHandlers.Handler> preparation) {
    public Bindings {
      checkers = Map.copyOf(checkers);
      modifiers = Map.copyOf(modifiers);
      inputModifiers = Map.copyOf(inputModifiers);
      lifecycle = List.copyOf(lifecycle);
      preparation = List.copyOf(preparation);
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

  private RecipeScriptCallbacks() {
  }

  static synchronized long begin(Function<ResourceLocation, JsonElement> selected) {
    generation = Math.incrementExact(generation);
    initialized = true;
    clearInlineCallbacks();
    selectedDeclaration = Objects.requireNonNull(selected);
    return generation;
  }

  public static synchronized void capture(ResourceLocation recipe, JsonObject source, Bindings bindings) {
    if (bindings.checkers().isEmpty()
        && bindings.modifiers().isEmpty()
        && bindings.inputModifiers().isEmpty()
        && bindings.lifecycle().isEmpty()
        && bindings.preparation().isEmpty()) {
      return;
    }
    if (selectedDeclaration == null) {
      throw new IllegalStateException("Recipe item callbacks require an active recipe reload");
    }
    INLINE.add(new Declaration(recipe, source, bindings));
  }

  public static synchronized void beginAdapters() {
    generation = Math.incrementExact(generation);
    initialized = true;
    clearInlineCallbacks();
    clearAdapterCallbacks();
  }

  public static synchronized void adapterChecker(ResourceLocation id, RecipeItemCallbacks.Checker checker) {
    ADAPTER_CHECKERS.put(id, checker);
  }

  public static synchronized void adapterModifier(ResourceLocation id, RecipeItemCallbacks.Modifier modifier) {
    ADAPTER_MODIFIERS.put(id, modifier);
  }

  public static synchronized void adapterInputModifier(ResourceLocation id, RecipeItemCallbacks.InputModifier modifier) {
    ADAPTER_INPUT_MODIFIERS.put(id, modifier);
  }

  public static synchronized void adapterPreparation(ResourceLocation id, RecipePreparationEvents.Handler handler) {
    requireScriptId(id);
    ADAPTER_PREPARATION.put(id, Objects.requireNonNull(handler));
  }

  private static void requireScriptId(ResourceLocation id) {
    if (!id.getNamespace().equals("kubejs") || id.toString().length() > 256) {
      throw new IllegalArgumentException("KubeJS item callbacks require bounded kubejs IDs");
    }
  }

  /**
   * An ID restored from a native source does not admit its skipped script's
   * callbacks.
   */
  static synchronized Snapshot snapshot(long callbackGeneration, Set<ResourceLocation> acceptedRecipes) {
    return snapshot(callbackGeneration, acceptedRecipes, List.of());
  }

  static synchronized Snapshot snapshot(long callbackGeneration, Set<ResourceLocation> acceptedRecipes, List<RecipePreparationHandlers.DerivedRecipe> derivedRecipes) {
    if (callbackGeneration != RecipeScriptSources.NO_CALLBACK_GENERATION
        && (callbackGeneration != generation || selectedDeclaration == null)) {
      throw new IllegalStateException("Recipe item callback capture changed before catalog staging");
    }
    var checkers = new LinkedHashMap<>(ADAPTER_CHECKERS);
    var modifiers = new LinkedHashMap<>(ADAPTER_MODIFIERS);
    var inputModifiers = new LinkedHashMap<>(ADAPTER_INPUT_MODIFIERS);
    var lifecycle = new ArrayList<RecipeDeclaredObservers.Handler>();
    var preparation = new ArrayList<RecipePreparationHandlers.Handler>();
    if (callbackGeneration != RecipeScriptSources.NO_CALLBACK_GENERATION) {
      for (var declaration : INLINE) {
        // Register only the exact declaration selected by the KubeJS recipe event.
        if (acceptedRecipes.contains(declaration.id())
            && selectedDeclaration.apply(declaration.id()) == declaration.source()) {
          var bindings = declaration.bindings();
          checkers.putAll(bindings.checkers());
          modifiers.putAll(bindings.modifiers());
          inputModifiers.putAll(bindings.inputModifiers());
          lifecycle.addAll(bindings.lifecycle());
          preparation.addAll(bindings.preparation());
        }
      }
    }

    appendAdapterPreparation(preparation, derivedRecipes);

    return new Snapshot(generation, initialized, checkers, modifiers, inputModifiers, lifecycle, preparation);
  }

  private static void appendAdapterPreparation(List<RecipePreparationHandlers.Handler> handlers, List<RecipePreparationHandlers.DerivedRecipe> derivedRecipes) {
    var byRecipe = new LinkedHashMap<RecipePreparationHandlers.Source, List<RecipePreparationHandlers.Handler>>();
    for (var handler : handlers) {
      byRecipe.computeIfAbsent(
          new RecipePreparationHandlers.Source(handler.machine(), handler.recipe()),
          key -> new ArrayList<>()).add(handler);
    }
    for (var derived : derivedRecipes) {
      var target = derived.target();
      var additions = new LinkedHashSet<RecipePreparationHandlers.Handler>();
      for (var inherited : derived.source().map(source -> byRecipe.getOrDefault(source, List.of())).orElse(List.of())) {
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
        var callback = ADAPTER_PREPARATION.get(binding.id());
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
      handlers.addAll(additions);
      byRecipe.put(target, List.copyOf(additions));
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
      clearInlineCallbacks();
    }
  }

  /**
   * Drops declarations between servers; staged snapshots from the old server
   * become stale.
   */
  public static synchronized void reset() {
    generation = Math.incrementExact(generation);
    initialized = false;
    clearInlineCallbacks();
    clearAdapterCallbacks();
    RecipePreparationHandlers.install(List.of());
  }

  private static void clearInlineCallbacks() {
    INLINE.clear();
    selectedDeclaration = null;
  }

  private static void clearAdapterCallbacks() {
    ADAPTER_CHECKERS.clear();
    ADAPTER_MODIFIERS.clear();
    ADAPTER_INPUT_MODIFIERS.clear();
    ADAPTER_PREPARATION.clear();
  }
}
