package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.machine.recipe.RecipeScriptCallbacks;
import com.lw.modularmachine.machine.recipe.RecipeScriptSources;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;

import java.util.ArrayList;
import java.util.List;

/** One typed registration window per ServerEvents.recipes event. */
public final class MachineItemRecipeKubeJSSources {

    private MachineItemRecipeKubeJSSources() {}

    /** Implemented on each KubeJS recipe event by its mixin. */
    public interface RecipeEvent {

        Registration MMCECE$registration();
    }

    public static final class Registration {

        private final List<RecipeScriptSources.Candidate> declarations = new ArrayList<>();
        private Thread owner;
        private boolean open;

        void begin(RecipeManager manager) {
            RecipeScriptSources
                    .capture(manager, generation -> new RecipeScriptSources.Snapshot(declarations, generation), this::release);
            owner = Thread.currentThread();
            open = true;
        }

        void requireOpen() {
            if (!open || owner != Thread.currentThread()) {
                throw new IllegalStateException("Machine recipes require an open recipe event on its registration thread");
            }
        }

        void submit(ResourceLocation id, MachineRecipeDeclaration declaration, RecipeScriptCallbacks.Bindings bindings) {
            requireOpen();
            declarations.add(new RecipeScriptSources.Candidate(id, declaration, bindings));
        }

        public void finish() {
            open = false;
            owner = null;
        }

        private void release() {
            finish();
            declarations.clear();
        }
    }
}
