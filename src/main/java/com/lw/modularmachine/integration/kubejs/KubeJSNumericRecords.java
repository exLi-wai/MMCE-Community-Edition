package com.lw.modularmachine.integration.kubejs;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.ScriptArgument;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;

import dev.latvian.mods.kubejs.script.TypeWrapperRegistry;
import dev.latvian.mods.rhino.Callable;
import dev.latvian.mods.rhino.Context;
import dev.latvian.mods.rhino.NativeMap;
import dev.latvian.mods.rhino.Wrapper;
import dev.latvian.mods.rhino.type.RecordTypeInfo;
import dev.latvian.mods.rhino.type.TypeInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Rhino converts object and array literals through the canonical record
 * constructor even when it is hidden from direct script calls. Validate fields
 * and numbers before Rhino supplies defaults or narrows numeric values.
 */
final class KubeJSNumericRecords {

    private KubeJSNumericRecords() {}

    static void register(TypeWrapperRegistry registry) {
        registry.register(ScriptArgument.class, (context, source, type) -> new ScriptArgument(Wrapper.unwrapped(source)));
        register(registry, UpgradeStartCost.class, List.of());
        register(registry, UpgradeRuntimeData.Update.class, List.of());
        register(registry, UpgradeRuntimeData.ItemUpdate.class, List.of("slot", "cost"));
        register(registry, UpgradeEntry.class, List.of("id", "speed", "energy", "fluid"));
        register(registry, UpgradeModifierRule.class, List.of("modifierKey", "modifier", "applications"));
        register(registry, RecipeModifier.class, List.of("target", "io", "operation", "value"));
    }

    private static <T extends Record> void register(TypeWrapperRegistry registry, Class<T> target, List<String> required) {
        var record = (RecordTypeInfo) TypeInfo.of(target);
        registry.register(
                target,
                (context, source, type) -> target
                        .cast(target.isInstance(source) ? source : convert(context, source, record, required)));
    }

    private static Object convert(Context context, Object source, RecordTypeInfo record, List<String> required) {
        var fields = record.recordComponents();
        String name = record.asClass().getSimpleName();
        var values = new HashMap<String, Object>();
        if (source instanceof List<?> list) {
            if (list.size() > fields.size()) {
                throw new IllegalArgumentException(name + " accepts at most " + fields.size() + " elements");
            }
            for (var field : fields.values()) {
                if (field.index() < list.size()) {
                    values.put(field.name(), list.get(field.index()));
                }
            }
        } else if (source instanceof Callable) {
            var writerType = TypeInfo.RAW_CONSUMER.withParams(TypeInfo.RAW_MAP.withParams(TypeInfo.STRING, TypeInfo.NONE));
            @SuppressWarnings("unchecked")
            var writer = (Consumer<Map<String, Object>>) context.jsToJava(source, writerType);
            writer.accept(values);
        } else if (source instanceof Map<?, ?> || source instanceof NativeMap) {
            var input = (Map<?, ?>) context.mapOf(source, TypeInfo.STRING, TypeInfo.NONE);
            input.forEach((key, value) -> values.put(key.toString(), value));
        } else {
            return context.reportConversionError(source, record);
        }
        for (String key : values.keySet()) {
            if (!fields.containsKey(key)) {
                throw new IllegalArgumentException(name + " has unknown field '" + key + "'");
            }
        }
        if (record.asClass() == UpgradeStartCost.class && values.isEmpty()) {
            throw new IllegalArgumentException("UpgradeStartCost requires consume or durability");
        }
        for (var field : fields.values()) {
            if (!values.containsKey(field.name())) {
                continue;
            }
            Object raw = Wrapper.unwrapped(values.get(field.name()));
            if (field.type().isInt()) {
                values.put(field.name(), KubeJSNumbers.integer(raw, field.name(), 0));
            } else if (field.type().isDouble()) {
                values.put(field.name(), KubeJSNumbers.coefficient(raw));
            }
        }
        for (String key : required) {
            if (values.get(key) == null) {
                throw new IllegalArgumentException(name + " requires field '" + key + "'");
            }
        }
        return record.createInstance(context, values);
    }
}
