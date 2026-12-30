package com.lw.modularmachine.registry;

import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import static com.lw.modularmachine.registry.GeneratedResourcePack.encode;

/** Only enabled, registrar-owned blocks contribute to this low-priority data pack. */
final class BlockDropResources {

    @FunctionalInterface
    interface Drop {

        @Nullable
        JsonObject loot(ResourceLocation block);
    }

    static final Drop SELF = BlockDropResources::itemTable;
    static final Drop NONE = block -> null;

    private record Declaration(Drop drop, boolean hatchTools) {}

    private final Map<ResourceLocation, Declaration> declarations = new LinkedHashMap<>();

    static Drop item(Supplier<? extends Item> supplier) {
        Objects.requireNonNull(supplier);
        return block -> {
            var item = Objects.requireNonNull(supplier.get(), "Missing drop for " + block);
            var id = BuiltInRegistries.ITEM.getResourceKey(item).orElseThrow(() -> new IllegalStateException("Unregistered drop for " + block));
            if (item == Items.AIR) {
                throw new IllegalStateException("Use noDrops() for " + block);
            }
            return itemTable(id.location());
        };
    }

    static Drop table(ResourceLocation table) {
        Objects.requireNonNull(table);
        return block -> {
            if (table.equals(block.withPrefix("blocks/"))) {
                // The caller supplies the block's own table directly.
                return null;
            }
            var loot = JsonIO.parseObject("""
                    {"type":"minecraft:block","pools":[{"rolls":1,"entries":[{"type":"minecraft:loot_table"}]}]}
                    """);
            entry(loot).addProperty("value", table.toString());
            return loot;
        };
    }

    private static JsonObject itemTable(ResourceLocation item) {
        var loot = JsonIO.parseObject("""
                {"type":"minecraft:block","pools":[{"rolls":1,"entries":[{"type":"minecraft:item"}],
                "conditions":[{"condition":"minecraft:survives_explosion"}]}]}
                """);
        entry(loot).addProperty("name", item.toString());
        return loot;
    }

    private static JsonObject entry(JsonObject loot) {
        return loot.getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject();
    }

    void declare(ResourceLocation block, Drop drop, boolean hatchTools) {
        declarations.put(block, new Declaration(drop, hatchTools));
    }

    void register(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.SERVER_DATA || declarations.isEmpty()) {
            return;
        }
        var pack = Pack.readMetaAndCreate(
                new PackLocationInfo("mmcece/block_drops", Component.literal("MMCE block drops"), PackSource.BUILT_IN, Optional.empty()),
                new GeneratedResourcePack.Snapshot("MMCE block drops", Map.of(), generate()),
                PackType.SERVER_DATA, new PackSelectionConfig(true, Pack.Position.BOTTOM, false));
        event.addRepositorySource(consumer -> consumer.accept(Objects.requireNonNull(pack)));
    }

    Map<ResourceLocation, IoSupplier<InputStream>> generate() {
        var data = new LinkedHashMap<ResourceLocation, IoSupplier<InputStream>>();
        var tools = new JsonArray();
        declarations.forEach((block, declaration) -> {
            if (declaration.hatchTools()) {
                tools.add(block.toString());
            }
            var drop = declaration.drop();
            var path = block.withPath("loot_table/blocks/" + block.getPath() + ".json");
            if (drop == SELF && BlockDropResources.class.getResource("/data/" + path.getNamespace() + "/" + path.getPath()) != null) {
                return;
            }
            var loot = drop.loot(block);
            if (loot != null) {
                data.put(path, encode(loot));
            }
        });
        if (!tools.isEmpty()) {
            var tag = new JsonObject();
            tag.add("values", tools);
            var bytes = encode(tag);
            data.put(ResourceLocation.withDefaultNamespace("tags/block/mineable/pickaxe.json"), bytes);
            data.put(ResourceLocation.withDefaultNamespace("tags/block/needs_stone_tool.json"), bytes);
        }
        return data;
    }
}
