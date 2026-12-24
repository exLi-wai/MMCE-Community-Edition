package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MeteorRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;

import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CelestialRecipeSelectorsTest {

    @Test
    void constellationConditionsKeepSeparateExactAnchorSelectorsAcrossFrozenNbt() {
        var codec = ConstellationRecipeData.CODEC.codec();
        var data = codec.parse(JsonOps.INSTANCE, JsonParser.parseString("""
                {"constellations":["test:star",{"constellation":"test:star","selector":"north"},
                  {"constellation":"test:star","selector":"south"},
                  {"constellation":"test:star","selector":"north"}]}
                """)).getOrThrow();
        assertEquals(3, data.conditions().size());
        assertEquals("", data.conditions().getFirst().selector());
        assertEquals("north", data.conditions().get(1).selector());
        assertEquals("south", data.conditions().getLast().selector());
        assertEquals(1, data.active().size());
        assertEquals(
                data,
                codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, data).getOrThrow()).getOrThrow());
        assertThrows(
                IllegalArgumentException.class,
                () -> new ConstellationRecipeData.Condition(ResourceLocation.parse("test:star"), "*"));
    }

    @Test
    void meteorLaunchFreezesSelectorWithoutMultiplyingCoverage() {
        var codec = MeteorRecipeData.CODEC.codec();
        var data = codec.parse(JsonOps.INSTANCE, JsonParser.parseString("""
                {"meteor_output":{"catalyst":"test:catalyst","count":2,"selector":"launch"}}
                """)).getOrThrow().scaled(3);
        assertEquals(6, data.output().orElseThrow().count());
        assertEquals("launch", data.output().orElseThrow().selector());
        assertEquals(
                data,
                codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, data).getOrThrow()).getOrThrow());
        assertThrows(
                IllegalArgumentException.class,
                () -> new MeteorRecipeData.Launch(ResourceLocation.parse("test:catalyst"), 1, "prefix:*"));
    }
}
