package com.lw.modularmachine.integration.kubejs.machine;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;

import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashSet;

/** Captured core-thread recipe allowlist; no live scheduler is exposed. */
public final class KubeJSFactoryRecipeThread {

    private final Thread owner = Thread.currentThread();
    private final String name;
    private final LinkedHashSet<ResourceLocation> recipes = new LinkedHashSet<>();

    private ResourceLocation lockedRecipe;
    private boolean enabled = true;
    private int priority;
    private int parallelLimit = FactoryThreadPreset.UNLIMITED_PARALLELISM;

    private KubeJSFactoryRecipeThread(String name) {
        if (!RecipeExecutionOptions.validThreadName(name)) {
            throw new IllegalArgumentException("Invalid core thread name");
        }
        this.name = name;
    }

    public static KubeJSFactoryRecipeThread createThread(String name) {
        return new KubeJSFactoryRecipeThread(name);
    }

    public static KubeJSFactoryRecipeThread createCoreThread(String name) {
        return new KubeJSFactoryRecipeThread(name);
    }

    public KubeJSFactoryRecipeThread addRecipe(String recipeName) {
        mutable();
        var id = KubeJSMachineBuilder.identifier(recipeName);
        recipes.add(id);
        return this;
    }

    private void mutable() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("Core thread declaration used outside its creating thread");
        }
    }

    public KubeJSFactoryRecipeThread setLockedRecipe(String recipe) {
        mutable();
        lockedRecipe = KubeJSMachineBuilder.identifier(recipe);
        return this;
    }

    public KubeJSFactoryRecipeThread setEnabled(boolean enabled) {
        mutable();
        this.enabled = enabled;
        return this;
    }

    public KubeJSFactoryRecipeThread setPriority(int priority) {
        mutable();
        this.priority = priority;
        return this;
    }

    public KubeJSFactoryRecipeThread setParallelLimit(int limit) {
        mutable();
        parallelLimit = limit;
        return this;
    }

    FactoryThreadPreset.Thread capture(boolean core, ResourceLocation machine) {
        mutable();
        if (!core && !recipes.isEmpty())
            throw new IllegalArgumentException(
                    machine + ".factory.threads[" + name + "].allowed_recipes requires a core thread");
        return new FactoryThreadPreset.Thread(name, lockedRecipe, enabled, priority, parallelLimit, recipes, core);
    }
}
