package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.machine.recipe.RecipeScriptCallbacks;
import com.lw.modularmachine.machine.recipe.RecipeScriptSources;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;

/** One typed registration window per ServerEvents.recipes event. */
public final class MachineItemRecipeKubeJSSources {
  private MachineItemRecipeKubeJSSources() {
  }

  /** Implemented on each KubeJS recipe event by its mixin. */
  public interface RecipeEvent {
    Registration MMCECE$registration();
  }

  public static final class Registration {
    private final Map<ResourceLocation, MachineRecipeDeclaration> declarations = new LinkedHashMap<>();
    private boolean open;

    void begin(RecipeManager manager) {
      RecipeScriptSources.capture(
          manager,
          declarations::get,
          generation -> new RecipeScriptSources.Snapshot(declarations, generation),
          this::release);
      open = true;
    }

    void submit(ResourceLocation id, MachineRecipeDeclaration declaration, RecipeScriptCallbacks.Bindings bindings) {
      if (!open) {
        throw new IllegalStateException("Machine recipe registration requires an open recipe event");
      }
      // Keep the last build and its callbacks together even if an earlier build
      // with this ID declared handlers and the replacement has none.
      RecipeScriptCallbacks.capture(id, declaration, bindings);
      declarations.put(id, declaration);
    }

    public void finish() {
      open = false;
    }

    private void release() {
      finish();
      declarations.clear();
    }
  }
}
