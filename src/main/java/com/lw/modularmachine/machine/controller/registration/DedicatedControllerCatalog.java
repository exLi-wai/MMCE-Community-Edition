package com.lw.modularmachine.machine.controller.registration;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.config.MachineStartupConfig;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionConfig;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionFiles;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Internal registration-only manifest, frozen before deferred block
 * registration.
 */
public final class DedicatedControllerCatalog {

    private static final String CONTROLLER_OVERLAY = "mmcece:block/overlay/controllers/overlay_controller";
    private static final String FACTORY_CONTROLLER_OVERLAY = "mmcece:block/overlay/controllers/overlay_factory_controller";

    /** Internal immutable resources for one controller appearance. */
    public record Appearance(ResourceLocation casing, ResourceLocation overlay, ResourceLocation model) {}

    public record Entry(
                        String id,
                        ResourceLocation machine,
                        boolean factory,
                        String name,
                        ResourceLocation casing,
                        ResourceLocation overlay,
                        ResourceLocation model,
                        Map<ControllerAppearanceState, Appearance> appearances) {

        public Entry {
            var copied = new EnumMap<ControllerAppearanceState, Appearance>(ControllerAppearanceState.class);
            copied.putAll(appearances);
            appearances = Collections.unmodifiableMap(copied);
        }

        public Entry(String id, ResourceLocation machine, boolean factory, String name, ResourceLocation casing, ResourceLocation overlay, ResourceLocation model) {
            this(id, machine, factory, name, casing, overlay, model, Map.of());
        }

        public Appearance baseAppearance() {
            return new Appearance(casing, overlay, model);
        }

        public Appearance appearance(ControllerAppearanceState state) {
            return appearances.getOrDefault(state, baseAppearance());
        }

        public String registryPath() {
            return id.contains("/") ? (factory ? "factory_controller/" : "controller/") + machine
                    .getNamespace() + "/" + machine.getPath() : (factory ? "factory_controller_" : "controller_") + id;
        }
    }

    public record Machine(
                          ResourceLocation id,
                          String translationKey,
                          int color,
                          boolean hasFactory,
                          boolean factoryOnly) {

        public Machine {
            MachineDefinition.requireTranslationKey(id, translationKey);
        }

        public Machine(ResourceLocation id, String translationKey, int color) {
            this(id, translationKey, color, false, false);
        }
    }

    static {
        ControllerStartup.freeze();
    }
    private static final boolean FACTORIES_BY_DEFAULT = MachineStartupConfig.enabledAtStartup();
    private static final List<Machine> MACHINES = scanMachines();
    private static final Map<ResourceLocation, Machine> BY_MACHINE = MACHINES.stream()
            .collect(Collectors.toUnmodifiableMap(Machine::id, machine -> machine));
    private static final List<Entry> ENTRIES = load();

    private DedicatedControllerCatalog() {}

    public static List<Entry> entries() {
        return ENTRIES;
    }

    public static List<Machine> machines() {
        return MACHINES;
    }

    static Machine machine(ResourceLocation id) {
        return BY_MACHINE.get(id);
    }

    public static boolean restartRequired() {
        try {
            return MachineStartupConfig.restartRequired() || !MACHINES.equals(scanMachines());
        } catch (RuntimeException invalid) {
            return true;
        }
    }

    private static List<Machine> scanMachines() {
        var directory = MachineDefinitionConfig.ensureDirectory();
        var machines = new TreeMap<ResourceLocation, Machine>();
        var skipped = new ArrayList<String>();

        List<Path> files;
        try {
            files = MachineDefinitionFiles.startupMachineFiles(directory);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot discover startup machines under " + directory, failure);
        }

        long remainingBytes = MachineDefinitionFiles.MAX_TOTAL_BYTES;
        for (var file : files) {
            var relative = directory.relativize(file);
            try {
                var bytes = MachineDefinitionFiles.readMachine(file, remainingBytes);
                remainingBytes -= bytes.length;
                var id = MachineDefinitionConfig.id(relative);
                if (!ResourceLocation.isValidPath(relative.toString().replace('\\', '/').toLowerCase(Locale.ROOT))) {
                    ModularMachine.LOGGER.info("Machine definition {} uses ID {}", relative, id);
                }
                var root = MachineDefinitionFiles.parse(bytes, relative.toString());
                String translation = MachineDefinitionParser.translationKey(id, root);
                int color = color(root);
                var flags = ControllerStartup.resolveRoles(id, MachineControllerRegistrationFlags.parse(root, id + ": $"));
                if (machines
                        .putIfAbsent(id, new Machine(id, translation, color, flags.hasFactory(), flags.factoryOnly())) != null) {
                    skipped.add(relative + ": duplicate machine id " + id);
                    ModularMachine.LOGGER.warn("Skipping duplicate machine definition {} (id {})", relative, id);
                }
            } catch (MachineDefinitionFiles.DirectorySizeLimitException tooLarge) {
                throw tooLarge;
            } catch (JsonParseException | IllegalArgumentException invalid) {
                skipped.add(relative + ": " + invalid.getMessage());
                ModularMachine.LOGGER.warn("Skipping invalid machine definition {}: {}", relative, invalid.getMessage());
            } catch (IOException io) {
                skipped.add(relative + ": I/O " + io.getMessage());
                ModularMachine.LOGGER.warn("Failed to read machine definition {}", relative, io);
            } catch (RuntimeException unexpected) {
                skipped.add(relative + ": " + unexpected);
                ModularMachine.LOGGER.warn("Failed to load machine definition {}", relative, unexpected);
            }
        }

        if (!skipped.isEmpty()) {
            ModularMachine.LOGGER.warn("[mmcece] {} invalid machine definition(s) skipped:", skipped.size());
            for (var message : skipped) {
                ModularMachine.LOGGER.warn("  - {}", message);
            }
        }
        return List.copyOf(machines.values());
    }

    private static List<Entry> load() {
        var result = new ArrayList<Entry>();
        var used = new HashSet<String>();
        for (var machine : MACHINES) {
            for (boolean factory : new boolean[] { false, true }) {
                if (controllerEnabled(machine, factory)) {
                    String id = (factory ? "factory/" : "ordinary/") + machine.id().getNamespace() + "/" + machine.id().getPath();
                    var entry = ControllerStartup.resolve(
                            new Entry(
                                    id,
                                    machine.id(),
                                    factory,
                                    "",
                                    location("mmcece:block/blockcasing_plain"),
                                    location(factory ? FACTORY_CONTROLLER_OVERLAY : CONTROLLER_OVERLAY),
                                    null));
                    if (!used.add(entry.id()))
                        throw new IllegalArgumentException("Duplicate controller ID " + entry.id());
                    result.add(entry);
                }
            }
        }
        ControllerStartup.validate(BY_MACHINE.keySet(), result);
        result.sort(Comparator.comparing(Entry::id));

        return List.copyOf(result);
    }

    private static boolean controllerEnabled(Machine machine, boolean factory) {
        return factory ? machine.hasFactory() || FACTORIES_BY_DEFAULT : !machine.factoryOnly();
    }

    public static String translation(ResourceLocation id) {
        var machine = BY_MACHINE.get(id);
        return machine == null ? MachineDefinition.defaultTranslationKey(id) : machine.translationKey();
    }

    public static int color(ResourceLocation id) {
        var machine = BY_MACHINE.get(id);
        return machine == null ? MachineStartupConfig.defaultCasingColorAtStartup() : machine.color();
    }

    /**
     * Original labels: an ordinary controller is "&lt;machine&gt; Controller" and a
     * factory controller is "&lt;machine&gt; Integration Controller". An explicit
     * startup name replaces the whole label.
     */
    public static MutableComponent displayName(Entry entry, String descriptionId) {
        if (!entry.name().isEmpty()) {
            return Component.translatableWithFallback(descriptionId, entry.name());
        }
        return Component.translatable(
                entry.factory() ? "block.mmcece.registered_factory_controller" : "block.mmcece.registered_controller",
                Component.translatable(translation(entry.machine())));
    }

    private static ResourceLocation location(String value) {
        var location = ResourceLocation.parse(value);
        if (location.getPath().isEmpty()) {
            throw new IllegalArgumentException("Empty controller resource path");
        }
        return location;
    }

    private static int color(JsonObject root) {
        if (root.has("color") && root.has("machine_color")) {
            throw new IllegalArgumentException("Use only one of color or machine_color");
        }
        var value = root.has("machine_color") ? root.get("machine_color") : root.get("color");
        if (value == null) {
            return MachineStartupConfig.defaultCasingColorAtStartup();
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Machine color must be a six-digit hexadecimal string");
        }
        String text = value.getAsString();
        if (text.startsWith("#")) {
            text = text.substring(1);
        }
        if (!text.matches("[0-9a-fA-F]{6}")) {
            throw new IllegalArgumentException("Machine color must be a six-digit hexadecimal string");
        }
        return Integer.parseInt(text, 16);
    }
}
