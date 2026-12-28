package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.structure.StructureScriptChecks;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Script declarations augment configuration-owned identities before descriptor
 * capture.
 */
public final class MachineDefinitionScripts {

    public record Declaration(
                              JsonObject structure,
                              Set<String> removed,
                              MachineSettings.Overrides settings,
                              List<StructureModifierDefinition.Group> groups) {

        public Declaration {
            structure = structure.deepCopy();
            removed = Set.copyOf(removed);
            groups = List.copyOf(groups);
            Objects.requireNonNull(settings);
        }

        @Override
        public JsonObject structure() {
            return structure.deepCopy();
        }

        void apply(JsonObject root) {
            removed.forEach(root::remove);
            structure.entrySet().forEach(field -> root.add(field.getKey(), field.getValue().deepCopy()));
        }
    }

    public record Snapshot(
                           long generation,
                           Map<ResourceLocation, Declaration> declarations,
                           Map<String, StructureScriptChecks.Condition> conditions) {

        public Snapshot {
            declarations = Map.copyOf(declarations);
            conditions = Map.copyOf(conditions);
        }

        void applyTo(ResourceLocation id, JsonElement source) {
            var declaration = declarations.get(id);
            if (declaration == null) {
                return;
            }
            if (source == null || !source.isJsonObject()) {
                throw new IllegalArgumentException("Script machine requires a configuration definition: " + id);
            }
            requireRegistered(id);
            declaration.apply(source.getAsJsonObject());
        }
    }

    private static volatile Snapshot current = new Snapshot(0, Map.of(), Map.of());
    private static final ThreadLocal<Snapshot> COMPILING = new ThreadLocal<>();

    private MachineDefinitionScripts() {}

    public static synchronized void stage(Map<ResourceLocation, Declaration> declarations, Map<String, StructureScriptChecks.Condition> conditions) {
        current = new Snapshot(Math.incrementExact(current.generation()), declarations, conditions);
    }

    public static Snapshot snapshot() {
        return current;
    }

    public static boolean current(Snapshot snapshot) {
        return current == snapshot;
    }

    /** Applies the generation's scripts to exclusively owned compilation inputs. */
    public static void applyInPlace(Map<ResourceLocation, JsonElement> sources, Snapshot snapshot) {
        snapshot.declarations().keySet().forEach(id -> snapshot.applyTo(id, sources.get(id)));
    }

    public static synchronized void clear() {
        current = new Snapshot(Math.incrementExact(current.generation()), Map.of(), Map.of());
    }

    public static <T> T compile(Snapshot snapshot, Supplier<T> operation) {
        var previous = COMPILING.get();
        COMPILING.set(snapshot);
        try {
            return StructureScriptChecks.capture(snapshot.conditions(), operation);
        } finally {
            if (previous == null) {
                COMPILING.remove();
            } else {
                COMPILING.set(previous);
            }
        }
    }

    static MachineSettings.Overrides overrides(ResourceLocation id) {
        var snapshot = COMPILING.get();
        var declaration = snapshot == null ? null : snapshot.declarations().get(id);
        return declaration == null ? MachineSettings.Overrides.EMPTY : declaration.settings();
    }

    static List<StructureModifierDefinition.Group> groups(ResourceLocation id) {
        var snapshot = COMPILING.get();
        var declaration = snapshot == null ? null : snapshot.declarations().get(id);
        return declaration == null ? List.of() : declaration.groups();
    }

    public static void requireRegistered(ResourceLocation id) {
        if (DedicatedControllerCatalog.machines().stream().noneMatch(machine -> machine.id().equals(id))) {
            throw new IllegalArgumentException(
                    "Unknown startup machine " + id + "; create its machinery configuration and restart both sides before using MachineBuilder");
        }
    }
}
