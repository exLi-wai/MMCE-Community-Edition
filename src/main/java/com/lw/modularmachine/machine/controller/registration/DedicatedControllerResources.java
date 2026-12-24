package com.lw.modularmachine.machine.controller.registration;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Appearance;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Machine;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/**
 * Internal generator for registered-controller resources; user resource packs
 * can override these defaults.
 */
public final class DedicatedControllerResources {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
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
            throw new IllegalStateException("Generated controller pack cannot be loaded");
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
                        models.computeIfAbsent(base, DedicatedControllerResources::model));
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
                                models.computeIfAbsent(override, DedicatedControllerResources::model));
                    }
                }
            }
            var state = new JsonObject();
            state.add("variants", variants);
            assets.put(resource("blockstates/" + path + ".json"), encode(state));
            var item = new JsonObject();
            item.addProperty("parent", "mmcece:block/" + modelPath(entry, ControllerAppearanceState.UNFORMED, "north_0"));
            assets.put(resource("models/item/" + path + ".json"), encode(item));
            var loot = read("/data/mmcece/loot_table/blocks/machine_controller.json");
            loot.getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject()
                    .addProperty("name", id);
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

    private static IoSupplier<InputStream> model(ModelKey key) {
        var appearance = key.appearance();
        if (appearance.model() != null) {
            // Custom models must supply all 24 keys: <model prefix>/<front>_<roll>.
            var model = new JsonObject();
            model.addProperty("parent", appearance.model() + "/" + key.pose());

            return encode(model);
        }
        var model = read("models/block/" + (key.factory() ? "factory/" : "controller/") + key.pose() + ".json");
        var textures = new JsonObject();
        textures.addProperty("casing", appearance.casing().toString());
        textures.addProperty("overlay", appearance.overlay().toString());
        model.add("textures", textures);
        tintCasingFaces(model);

        return encode(model);
    }

    private static JsonObject read(String relative) {
        String path = relative.startsWith("/") ? relative : "/assets/mmcece/" + relative;
        try (var input = DedicatedControllerResources.class.getResourceAsStream(path)) {
            if (input == null) {
                throw new IllegalStateException("Missing controller resource template " + path);
            }
            return JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read controller resource template " + path, failure);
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
        byte[] bytes = GSON.toJson(value).getBytes(StandardCharsets.UTF_8);

        return () -> new ByteArrayInputStream(bytes);
    }
}
