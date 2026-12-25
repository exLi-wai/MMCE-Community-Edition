package com.lw.modularmachine.integration.kubejs;

import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiRegistration;
import com.lw.modularmachine.integration.kubejs.lifecycle.KubeJSRecipeLifecycleRegistration;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSMachineRegistration;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeAdapterRegistration;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeLoading;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSUpgradeHandlerRegistration;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;

import com.google.gson.JsonElement;
import dev.latvian.mods.kubejs.core.RecipeManagerKJS;
import dev.latvian.mods.kubejs.event.EventGroup;
import dev.latvian.mods.kubejs.event.EventGroupRegistry;
import dev.latvian.mods.kubejs.event.EventHandler;
import dev.latvian.mods.kubejs.plugin.ClassFilter;
import dev.latvian.mods.kubejs.plugin.KubeJSPlugin;
import dev.latvian.mods.kubejs.recipe.RecipesKubeEvent;
import dev.latvian.mods.kubejs.recipe.schema.RecipeSchemaRegistry;
import dev.latvian.mods.kubejs.script.BindingRegistry;
import dev.latvian.mods.kubejs.script.ScriptManager;
import dev.latvian.mods.kubejs.script.TypeWrapperRegistry;

import java.util.Map;

/**
 * KubeJS plugin lifecycle and stable event identities; implementation lives in
 * focused bridges.
 */
public final class MMCECEKubeJSPlugin implements KubeJSPlugin {

    public static final EventGroup EVENTS = EventGroup.of("MMCECEUpgradeEvents");
    public static final EventGroup RECIPE_LIFECYCLE_EVENTS = EventGroup.of("MMCECERecipeEvents");
    public static final EventGroup RECIPE_ADAPTER_EVENTS = EventGroup.of("MMCECERecipeAdapterEvents");
    public static final EventGroup MACHINE_EVENTS = EventGroup.of("MMEvents");
    public static final EventGroup GUI_EVENTS = EventGroup.of("MMCECEGuiEvents");
    private static final EventHandler REGISTER_MACHINE_HANDLERS = MACHINE_EVENTS
            .common("register", () -> KubeJSMachineRegistration.class);
    private static final EventHandler REGISTER_HANDLERS = EVENTS
            .server("register", () -> KubeJSUpgradeHandlerRegistration.class);
    private static final EventHandler REGISTER_RECIPE_LIFECYCLE_HANDLERS = RECIPE_LIFECYCLE_EVENTS
            .server("register", () -> KubeJSRecipeLifecycleRegistration.class);
    private static final EventHandler REGISTER_RECIPE_ADAPTERS = RECIPE_ADAPTER_EVENTS
            .server("register", () -> KubeJSRecipeAdapterRegistration.class);
    private static final EventHandler REGISTER_GUI_EXTENSIONS = GUI_EVENTS
            .client("register", () -> KubeJSGuiRegistration.class);

    private static final KubeJSScriptRegistration SCRIPT_REGISTRATION = new KubeJSScriptRegistration(
            REGISTER_MACHINE_HANDLERS,
            REGISTER_HANDLERS,
            REGISTER_RECIPE_LIFECYCLE_HANDLERS,
            REGISTER_RECIPE_ADAPTERS,
            REGISTER_GUI_EXTENSIONS);

    @Override
    public void init() {
        KubeJSServerHandlers.register();
    }

    @Override
    public void registerBindings(BindingRegistry registry) {
        KubeJSScriptBindings.registerBindings(registry);
    }

    @Override
    public void registerRecipeSchemas(RecipeSchemaRegistry schemas) {
        SCRIPT_REGISTRATION.registerRecipeAdapters(schemas);
    }

    @Override
    public void beforeRecipeLoading(RecipesKubeEvent event, RecipeManagerKJS manager, Map<ResourceLocation, JsonElement> recipes) {
        KubeJSRecipeLoading.beforeRecipeLoading(event, (RecipeManager) manager);
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        registry.register(EVENTS);
        registry.register(RECIPE_LIFECYCLE_EVENTS);
        registry.register(RECIPE_ADAPTER_EVENTS);
        registry.register(MACHINE_EVENTS);
        registry.register(GUI_EVENTS);
    }

    @Override
    public void registerTypeWrappers(TypeWrapperRegistry registry) {
        KubeJSNumericRecords.register(registry);
    }

    @Override
    public void registerClasses(ClassFilter filter) {
        KubeJSScriptBindings.registerClasses(filter);
    }

    @Override
    public void beforeScriptsLoaded(ScriptManager manager) {
        SCRIPT_REGISTRATION.beforeScriptsLoaded(manager);
    }

    @Override
    public void afterScriptsLoaded(ScriptManager manager) {
        SCRIPT_REGISTRATION.afterScriptsLoaded(manager);
    }
}
