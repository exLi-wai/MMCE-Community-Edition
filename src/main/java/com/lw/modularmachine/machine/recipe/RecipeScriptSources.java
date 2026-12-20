package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongFunction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;

/** Internal declarations scoped to one prospective recipe manager. */
public final class RecipeScriptSources {
  public static final long NO_CALLBACK_GENERATION = 0;

  public record Snapshot(Map<ResourceLocation, MachineRecipeDeclaration> declarations, long callbackGeneration) {
    private static final Snapshot EMPTY = new Snapshot(Map.of(), NO_CALLBACK_GENERATION);

    public Snapshot {
      declarations = Map.copyOf(declarations);
    }
  }

  private record Capture(LongFunction<Snapshot> source, long callbackGeneration, Runnable release) {
    void close() {
      release.run();
      RecipeScriptCallbacks.end(callbackGeneration);
    }
  }

  private static final Map<RecipeManager, Capture> CAPTURED = new IdentityHashMap<>();

  private RecipeScriptSources() {
  }

  /**
   * Called by the platform recipe hook; no snapshot is taken before its recipe
   * event.
   */
  public static synchronized void capture(RecipeManager manager, Function<ResourceLocation, MachineRecipeDeclaration> selectedDeclaration, LongFunction<Snapshot> source, Runnable release) {
    Objects.requireNonNull(manager, "manager");
    Objects.requireNonNull(source, "source");
    var previous = CAPTURED.put(
        manager,
        new Capture(source, RecipeScriptCallbacks.begin(selectedDeclaration), Objects.requireNonNull(release)));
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
