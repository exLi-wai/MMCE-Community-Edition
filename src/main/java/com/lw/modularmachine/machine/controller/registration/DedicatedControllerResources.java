package com.lw.modularmachine.machine.controller.registration;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Appearance;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Machine;
import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Internal generator for registered-controller resources; user resource packs
 * can override these defaults.
 */
public final class DedicatedControllerResources {

    private static DedicatedControllerPack.Snapshot snapshot;

    private DedicatedControllerResources() {}

    public static synchronized void register(AddPackFindersEvent event) {
        var machines = DedicatedControllerCatalog.machines();
        var entries = DedicatedControllerCatalog.entries();
        if (entries.isEmpty() && machines.isEmpty()) {
            return;
        }
        if (snapshot == null) {
            snapshot = generate(machines, entries);
        }
        var pack = Pack.readMetaAndCreate(
                new PackLocationInfo(
                        "mmcece/dedicated_controllers",
                        Component.literal("MMCE dedicated controllers"),
                        PackSource.BUILT_IN,
                        Optional.empty()),
                snapshot,
                event.getPackType(),
                new PackSelectionConfig(true, Pack.Position.BOTTOM, false));
        if (pack == null) {
            ModularMachine.LOGGER.warn("Skipping unreadable generated controller pack for {}", event.getPackType());
            return;
        }
        event.addRepositorySource(consumer -> consumer.accept(pack));
    }

    private static DedicatedControllerPack.Snapshot generate(List<Machine> machines, List<Entry> entries) {
        var assets = new LinkedHashMap<ResourceLocation, IoSupplier<InputStream>>();
        var data = new LinkedHashMap<ResourceLocation, IoSupplier<InputStream>>();
        var blueprint = encode(blueprintModel());
        for (var machine : machines) {
            String path = "models/item/blueprint/" + machine.id().getNamespace() + "/" + machine.id().getPath() + ".json";
            assets.put(resource(path), blueprint);
        }

        // Distinct model paths can share the same encoded appearance.
        var models = new HashMap<ModelKey, IoSupplier<InputStream>>();
        var templates = new HashMap<String, JsonObject>();
        var loot = lootTemplate();
        var mineable = new JsonArray();
        var names = new JsonObject();
        for (var entry : entries) {
            String path = entry.registryPath();
            String id = "mmcece:" + path;
            var variants = new JsonObject();
            for (var pose : MachineOrientation.all()) {
                String key = "facing=" + pose.front().getSerializedName() + ",roll=" + pose.roll();
                var base = new ModelKey(entry.factory(), entry.baseAppearance(), pose.key());
                assets.put(
                        resource("models/block/dedicated/" + entry.id() + "/" + pose.key() + ".json"),
                        models.computeIfAbsent(base, modelKey -> model(modelKey, templates)));
                for (var appearance : ControllerAppearanceState.values()) {
                    String modelPath = modelPath(entry, appearance, pose.key());
                    var variant = new JsonObject();
                    variant.addProperty("model", "mmcece:block/" + modelPath);
                    // Real formation and visibility remain independent of the model choice.
                    variants.add(key + ",appearance=" + appearance.getSerializedName(), variant);
                    var resources = entry.appearance(appearance);
                    if (!resources.equals(base.appearance())) {
                        var override = new ModelKey(entry.factory(), resources, pose.key());
                        assets.put(
                                resource("models/block/" + modelPath + ".json"),
                                models.computeIfAbsent(override, modelKey -> model(modelKey, templates)));
                    }
                }
            }
            var state = new JsonObject();
            state.add("variants", variants);
            assets.put(resource("blockstates/" + path + ".json"), encode(state));
            var item = new JsonObject();
            item.addProperty("parent", "mmcece:block/" + modelPath(entry, ControllerAppearanceState.UNFORMED, "north_0"));
            assets.put(resource("models/item/" + path + ".json"), encode(item));
            // encode freezes the bytes before the next entry changes the item name.
            lootEntry(loot).addProperty("name", id);
            data.put(resource("loot_table/blocks/" + path + ".json"), encode(loot));
            mineable.add(id);
            if (!entry.name().isEmpty()) {
                names.addProperty("block.mmcece." + path, entry.name());
            }
        }
        var tag = new JsonObject();
        tag.add("values", mineable);
        var tools = encode(tag);
        data.put(ResourceLocation.withDefaultNamespace("tags/block/mineable/pickaxe.json"), tools);
        data.put(ResourceLocation.withDefaultNamespace("tags/block/needs_iron_tool.json"), tools);
        var translations = encode(names);
        assets.put(resource("lang/en_us.json"), translations);
        assets.put(resource("lang/zh_cn.json"), translations);

        return new DedicatedControllerPack.Snapshot(encode(metadata()), assets, data);
    }

    private static ResourceLocation resource(String path) {
        return ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, path);
    }

    private static JsonObject metadata() {
        var metadata = new JsonObject();
        var pack = new JsonObject();
        pack.addProperty("pack_format", 34);
        var supported = new JsonObject();
        supported.addProperty("min_inclusive", 34);
        supported.addProperty("max_inclusive", 48);
        pack.add("supported_formats", supported);
        pack.addProperty("description", "MMCE startup dedicated controller resources");
        metadata.add("pack", pack);

        return metadata;
    }

    private static JsonObject blueprintModel() {
        var blueprint = new JsonObject();
        blueprint.addProperty("parent", "minecraft:item/generated");
        var texture = new JsonObject();
        texture.addProperty("layer0", "mmcece:item/blueprint");
        blueprint.add("textures", texture);

        return blueprint;
    }

    private static String modelPath(Entry entry, ControllerAppearanceState state, String pose) {
        if (entry.appearance(state).equals(entry.baseAppearance())) {
            return "dedicated/" + entry.id() + "/" + pose;
        }

        return "dedicated_appearance/" + state.getSerializedName() + "/" + entry.id() + "/" + pose;
    }

    private record ModelKey(boolean factory, Appearance appearance, String pose) {}

    private static IoSupplier<InputStream> model(ModelKey key, Map<String, JsonObject> templates) {
        var appearance = key.appearance();
        if (appearance.model() != null) {
            // Custom models must supply all 24 keys: <model prefix>/<front>_<roll>.
            var model = new JsonObject();
            model.addProperty("parent", appearance.model() + "/" + key.pose());

            return encode(model);
        }
        String path = "/assets/mmcece/models/block/" + (key.factory() ? "factory/" : "controller/") + key.pose() + ".json";
        var model = templates.computeIfAbsent(path, DedicatedControllerResources::modelTemplate).deepCopy();
        var textures = new JsonObject();
        textures.addProperty("casing", appearance.casing().toString());
        textures.addProperty("overlay", appearance.overlay().toString());
        model.add("textures", textures);

        return encode(model);
    }

    private static JsonObject modelTemplate(String path) {
        try {
            var model = read(path);
            tintCasingFaces(model);
            return model;
        } catch (IOException | RuntimeException invalid) {
            ModularMachine.LOGGER.warn("Using casing model for invalid controller template {} ({})", path, invalid.getMessage());
            var fallback = new JsonObject();
            fallback.addProperty("parent", "mmcece:block/ported_shell");

            return fallback;
        }
    }

    private static JsonObject lootTemplate() {
        String path = "/data/mmcece/loot_table/blocks/machine_controller.json";
        try {
            var loot = read(path);
            lootEntry(loot);
            return loot;
        } catch (IOException | RuntimeException invalid) {
            ModularMachine.LOGGER.warn("Using self-drop for invalid controller loot template {} ({})", path, invalid.getMessage());
            return JsonIO.parseObject("""
                    {"type":"minecraft:block","pools":[{"rolls":1,"entries":[{"type":"minecraft:item"}],
                    "conditions":[{"condition":"minecraft:survives_explosion"}]}]}
                    """);
        }
    }

    private static JsonObject lootEntry(JsonObject loot) {
        return loot.getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject();
    }

    private static JsonObject read(String path) throws IOException {
        try (var input = DedicatedControllerResources.class.getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("Missing template");
            }
            var json = JsonIO.parseUtf8(input.readAllBytes());
            if (!json.isJsonObject()) {
                throw new IOException("Expected an object");
            }
            return json.getAsJsonObject();
        }
    }

    private static void tintCasingFaces(JsonObject model) {
        var elements = model.getAsJsonArray("elements");
        if (elements == null) {
            return;
        }
        for (var element : elements) {
            if (!element.isJsonObject() || !element.getAsJsonObject().has("faces")) {
                continue;
            }
            var faces = element.getAsJsonObject().getAsJsonObject("faces");
            for (var face : faces.entrySet()) {
                var faceData = face.getValue();
                if (faceData.isJsonObject() && faceData.getAsJsonObject().has("texture") && "#casing".equals(faceData.getAsJsonObject().get("texture").getAsString())) {
                    faceData.getAsJsonObject().addProperty("tintindex", 0);
                }
            }
        }
    }

    private static IoSupplier<InputStream> encode(JsonObject value) {
        byte[] bytes = JsonIO.pretty(value).getBytes(StandardCharsets.UTF_8);

        return () -> new ByteArrayInputStream(bytes);
    }
}
