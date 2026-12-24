package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.rhino.ContextFactory;

import java.util.List;
import java.util.Map;

/**
 * Real Rhino registration used only by the isolated adapter publication test.
 */
public final class AdapterPreparationScriptFixtures {

    private AdapterPreparationScriptFixtures() {}

    public static Map<ResourceLocation, List<RecipeAdapterImport>> capture(HolderLookup.Provider registries) {
        var registration = new KubeJSRecipeAdapterRegistration(registries);
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        context.addToScope(scope, "event", registration);
        context.evaluateString(scope, """
                event.create('test:intermediate', 'test:source')
                  .addPreCheckHandler(e => e.setParallelism(4))
                  .addPreTickHandler(e => { if (e.getParallelism() > 1) e.preventProgressing('paused') })
                  .build()
                event.create('mmcece:test_recipe_resources', 'test:intermediate')
                  .addPostCheckHandler(e => e.setParallelism(2))
                  .addFactoryPreTickHandler(e => e.preventProgressing('factory paused'))
                  .build()
                """, "generated-adapter-preparation", 1, null);
        registration.seal();
        return registration.snapshot();
    }
}
