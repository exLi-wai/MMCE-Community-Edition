package com.lw.modularmachine.registry;

import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class BlockDropResourcesTest {

    private static final ResourceLocation HATCH = ResourceLocation.parse("mmcece:test_drop_hatch");
    private static final ResourceLocation LOOT = ResourceLocation.parse("mmcece:loot_table/blocks/test_drop_hatch.json");

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static JsonObject read(IoSupplier<InputStream> file) throws IOException {
        try (var stream = file.get()) {
            return JsonIO.parseUtf8(stream.readAllBytes()).getAsJsonObject();
        }
    }

    private static JsonObject pool(IoSupplier<InputStream> file) throws IOException {
        return read(file).getAsJsonArray("pools").get(0).getAsJsonObject();
    }

    @Test
    void selfDropHasExplosionConditionAndBothMiningTags() throws IOException {
        var resources = new BlockDropResources();
        resources.declare(HATCH, BlockDropResources.SELF, true);
        var data = resources.generate();
        var pool = pool(data.get(LOOT));
        assertEquals(HATCH.toString(), pool.getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
        assertEquals("minecraft:survives_explosion", pool.getAsJsonArray("conditions").get(0).getAsJsonObject().get("condition").getAsString());
        assertEquals(3, data.size());
        for (String path : new String[] { "mineable/pickaxe", "needs_stone_tool" }) {
            var tag = read(data.get(ResourceLocation.withDefaultNamespace("tags/block/" + path + ".json")));
            assertEquals(HATCH.toString(), tag.getAsJsonArray("values").get(0).getAsString());
        }
    }

    @Test
    void customItemIsResolvedOnlyOnGeneration() throws IOException {
        var calls = new AtomicInteger();
        var resources = new BlockDropResources();
        resources.declare(HATCH, BlockDropResources.item(() -> {
            calls.incrementAndGet();
            return Items.IRON_INGOT;
        }), false);
        assertEquals(0, calls.get());
        var data = resources.generate();
        assertEquals(1, calls.get());
        assertEquals(1, data.size());
        assertEquals("minecraft:iron_ingot", pool(data.get(LOOT)).getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test
    void tableReferencesHaveNoExtraExplosionRollOrSelfRecursion() throws IOException {
        var resources = new BlockDropResources();
        resources.declare(HATCH, BlockDropResources.table(ResourceLocation.parse("minecraft:blocks/stone")), false);
        var pool = pool(resources.generate().get(LOOT));
        var entry = pool.getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("minecraft:loot_table", entry.get("type").getAsString());
        assertEquals("minecraft:blocks/stone", entry.get("value").getAsString());
        assertFalse(pool.has("conditions"));
        assertNull(BlockDropResources.table(HATCH.withPrefix("blocks/")).loot(HATCH));
    }

    @Test
    void noDropsKeepsToolsAndExistingLootIsPreserved() {
        var resources = new BlockDropResources();
        resources.declare(HATCH, BlockDropResources.NONE, true);
        resources.declare(ResourceLocation.parse("mmcece:item_input_bus_tiny"), BlockDropResources.SELF, true);
        var data = resources.generate();
        assertEquals(2, data.size());
        assertFalse(data.containsKey(LOOT));
        assertFalse(data.containsKey(ResourceLocation.parse("mmcece:loot_table/blocks/item_input_bus_tiny.json")));
    }
}
