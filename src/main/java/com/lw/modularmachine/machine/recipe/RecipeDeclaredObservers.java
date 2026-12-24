package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Internal generation-installed inline RecipeBuilder observers at existing
 * committed lifecycle boundaries.
 */
public final class RecipeDeclaredObservers {

    public record Handler(
                          ResourceLocation id,
                          ResourceLocation machine,
                          ResourceLocation recipe,
                          RecipeLifecycleEvents.Type type,
                          boolean factoryOnly,
                          RecipeLifecycleEvents.Listener listener) {}

    private RecipeDeclaredObservers() {}

    static void install(List<Handler> handlers) {
        if (handlers.isEmpty()) {
            RecipeLifecyclePublisher.installDeclaredObserver(Set.of(), null);
            return;
        }
        record Target(ResourceLocation machine, RecipeLifecycleEvents.Type type, ResourceLocation recipe) {}
        record Indexed(int order, Handler handler) {}
        var byTarget = new HashMap<Target, List<Indexed>>();
        var types = new HashSet<RecipeLifecycleEvents.Type>();
        int order = 0;
        for (var handler : handlers) {
            types.add(handler.type());
            var key = new Target(handler.machine(), handler.type(), handler.recipe());
            byTarget.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Indexed(order++, handler));
        }
        var reported = new HashSet<ResourceLocation>();
        RecipeLifecyclePublisher.installDeclaredObserver(Set.copyOf(types), context -> {
            // A batch can mention the same recipe in multiple runs and both snapshots.
            var recipes = new HashSet<ResourceLocation>();
            context.before().forEach(run -> recipes.add(run.recipeId()));
            context.after().forEach(run -> recipes.add(run.recipeId()));
            var matching = new TreeMap<Integer, Handler>();
            for (var recipe : recipes) {
                var target = new Target(context.machine(), context.type(), recipe);
                for (var entry : byTarget.getOrDefault(target, List.of())) {
                    if (!entry.handler().factoryOnly() || context.factory()) {
                        matching.put(entry.order(), entry.handler());
                    }
                }
            }
            for (var handler : matching.values()) {
                try {
                    handler.listener().onEvent(context);
                } catch (RuntimeException failure) {
                    if (reported.add(handler.id())) {
                        ModularMachine.LOGGER.warn("Inline RecipeBuilder handler {} failed", handler.id(), failure);
                    }
                }
            }
        });
    }
}
