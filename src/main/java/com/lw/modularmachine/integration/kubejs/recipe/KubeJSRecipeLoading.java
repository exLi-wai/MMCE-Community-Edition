package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.machine.recipe.MachineRecipeRegistries;

import net.minecraft.world.item.crafting.RecipeManager;

import dev.latvian.mods.kubejs.recipe.NamespaceFunction;
import dev.latvian.mods.kubejs.recipe.RecipeTypeFunction;
import dev.latvian.mods.kubejs.recipe.RecipesKubeEvent;
import dev.latvian.mods.kubejs.recipe.schema.RecipeNamespace;
import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.LinkedHashMap;

/**
 * Internal native recipe visibility and capture at the existing before-loading
 * callback.
 */
@HideFromJS
public final class KubeJSRecipeLoading {

    private KubeJSRecipeLoading() {}

    /** Internal integration bridge; unavailable to scripts. */
    @HideFromJS
    public static void beforeRecipeLoading(RecipesKubeEvent event, RecipeManager manager) {
        hideMachineRecipeFunction(event);
        ((MachineItemRecipeKubeJSSources.RecipeEvent) event).MMCECE$registration().begin(manager);
    }

    private static void hideMachineRecipeFunction(RecipesKubeEvent event) {
        var id = MachineRecipeRegistries.ITEM_SERIALIZER.getId();
        var namespace = event.recipeSchemaStorage.namespaces.get(id.getNamespace());
        if (namespace == null) {
            return;
        }
        // KubeJSRecipesEventMixin filters the script-facing flat map. Omit the
        // namespace function too, while preserving the schema namespace and internal
        // type lookup used by the platform.
        var visibleNamespace = new RecipeNamespace(namespace.storage, namespace.name);
        var functions = new LinkedHashMap<String, RecipeTypeFunction>();
        for (var entry : namespace.entrySet()) {
            if (entry.getValue().serializerKey.location().equals(id)) {
                continue;
            }
            visibleNamespace.put(entry.getKey(), entry.getValue());
            functions.put(entry.getValue().id.getPath(), event.getRecipeFunction(entry.getValue().id.toString()));
        }
        event.getRecipes().put(namespace.name, new NamespaceFunction(visibleNamespace, functions));
    }
}
