package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;

import static com.lw.modularmachine.machine.structure.definition.MachineDefinitionJson.*;

/**
 * Reads machine-local settings from the current file before applying explicit
 * script edits.
 */
final class MachineSettingsJson {

    private MachineSettingsJson() {}

    static MachineSettings resolve(JsonObject root, String path, MachineSettings.Overrides script) {
        var parallel = section(root, "parallel", path, "internal", "maximum");
        var factory = section(root, "factory", path, "maximum_threads", "maximum_extra_threads", "threads");
        var internal = number(parallel, "internal", path + ".parallel", 0);
        var maximum = limit(root, "max-parallelism", parallel, "parallel", "maximum", path, 1);
        var total = limit(root, "max-threads", factory, "factory", "maximum_threads", path, 0);
        var extra = number(factory, "maximum_extra_threads", path + ".factory", 0);
        if (total != null && extra != null)
            throw error(path + ".factory", "Use either maximum_extra_threads or maximum_threads");
        if (script.threadLimit() != null || script.extraThreads() >= 0) {
            total = script.threadLimit();
            extra = script.extraThreads();
        }
        int extraLimit = extra == null ? -1 : extra;
        var preset = threads(factory, path + ".factory", script, total, extraLimit);
        if (extraLimit >= 0 && (long) preset.cores().size() + extraLimit > Integer.MAX_VALUE)
            throw error(path + ".factory.maximum_threads", "Factory thread limit must fit a non-negative int");

        var action = root.has("failure_action") ? RecipeFailureAction
                .parse(string(root.get("failure_action"), path + ".failure_action")) : null;
        return new MachineSettings(
                pick(script.parallelizable(), flag(root, "parallelizable", path, null)),
                pick(script.internalParallelism(), pick(internal, 0)),
                pick(script.maximumParallelism(), maximum),
                total,
                preset,
                script.modifiers(),
                pick(script.requiresBlueprint(), flag(root, "requires_blueprint", path, false)),
                pick(script.failureAction(), action),
                pick(script.prefix(), text(root, "prefix", path, "")),
                pick(script.energyTransfer(), transfer(root, path, 0)));
    }

    private static <T> T pick(T override, T fallback) {
        return override == null ? fallback : override;
    }

    private static JsonObject section(JsonObject root, String key, String path, String... names) {
        if (!root.has(key))
            return new JsonObject();
        var value = object(root.get(key), path + "." + key);
        fields(value, path + "." + key, names);
        return value;
    }

    private static Integer limit(JsonObject root, String alias, JsonObject section, String key, String field, String path, int minimum) {
        if (root.has(alias) && section.has(field))
            throw error(path, "Use only one of " + key + "." + field + " or " + alias);
        return root.has(alias) ? number(root, alias, path, minimum) : number(section, field, path + "." + key, minimum);
    }

    private static Integer number(JsonObject owner, String key, String path, int minimum) {
        if (!owner.has(key))
            return null;
        long value = integer(owner.get(key), path + "." + key);
        if (value < minimum || value > Integer.MAX_VALUE)
            throw error(path + "." + key, "Integer outside supported range");
        return (int) value;
    }

    private static String text(JsonObject owner, String key, String path, String fallback) {
        return owner.has(key) ? string(owner.get(key), path + "." + key) : fallback;
    }

    private static Boolean flag(JsonObject owner, String key, String path, Boolean fallback) {
        return owner.has(key) ? Boolean.valueOf(MachineDefinitionParser.bool(owner.get(key), path + "." + key)) : fallback;
    }

    private static int transfer(JsonObject root, String path, int fallback) {
        if (!root.has("operation"))
            return fallback;
        var operation = section(root, "operation", path, "type", "energy_per_tick");
        if (!"energy_transfer".equals(string(operation.get("type"), path + ".operation.type")))
            throw error(path + ".operation.type", "Unsupported operation");
        var amount = number(operation, "energy_per_tick", path + ".operation", 1);
        if (amount == null)
            throw error(path + ".operation.energy_per_tick", "Expected integer");
        return amount;
    }

    private static FactoryThreadPreset threads(JsonObject factory, String path, MachineSettings.Overrides script, Integer total, int extra) {
        var threads = new LinkedHashMap<String, FactoryThreadPreset.Thread>();
        boolean explicit = factory.has("threads") || script.clearThreads();
        if (factory.has("threads")) {
            int index = 0;
            for (var value : array(factory.get("threads"), path + ".threads")) {
                var location = path + ".threads[" + (index++) + "]";
                var preset = thread(object(value, location), location);
                if (threads.putIfAbsent(preset.id(), preset) != null)
                    throw error(location, "Duplicate factory thread " + preset.id());
            }
        }
        if (script.clearThreads())
            threads.clear();
        script.threads().forEach(thread -> threads.put(thread.id(), thread));
        if (!explicit && threads.isEmpty() && extra != 0 && !Integer.valueOf(0).equals(total))
            return new FactoryThreadPreset(FactoryThreadPreset.defaults().threads(), extra);
        return new FactoryThreadPreset(List.copyOf(threads.values()), extra);
    }

    private static FactoryThreadPreset.Thread thread(JsonObject root, String path) {
        fields(root, path, "id", "locked_recipe", "enabled", "priority", "parallel_limit", "allowed_recipes", "core");
        var id = string(root.get("id"), path + ".id");
        var core = flag(root, "core", path, root.has("allowed_recipes"));
        var locked = root.get("locked_recipe");
        var allowed = new HashSet<ResourceLocation>();
        if (root.has("allowed_recipes"))
            for (var value : array(root.get("allowed_recipes"), path + ".allowed_recipes"))
                allowed.add(recipeId(value, id, path + ".allowed_recipes"));
        if (!core && !allowed.isEmpty())
            throw error(path + ".allowed_recipes", "Thread " + id + " must be core to declare a non-empty recipe allowlist");
        return new FactoryThreadPreset.Thread(
                id,
                locked == null || locked.isJsonNull() ? null : recipeId(locked, id, path + ".locked_recipe"),
                flag(root, "enabled", path, true),
                pick(number(root, "priority", path, Integer.MIN_VALUE), 0),
                pick(number(root, "parallel_limit", path, 1), FactoryThreadPreset.UNLIMITED_PARALLELISM),
                allowed,
                core);
    }

    private static ResourceLocation recipeId(JsonElement value, String thread, String path) {
        var id = ResourceLocation.tryParse(string(value, path));
        if (!RecipeExecutionOptions.validRecipeId(id))
            throw error(path, "Invalid recipe ID or network length exceeded for thread " + thread);
        return id;
    }
}
