package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeStackPrototype;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Native symbolic inputs and authoritative staged members across actual codecs.
 */
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class ItemMatcherCodecGameTests {

    private static final ResourceLocation TAG = ResourceLocation.parse("typed_test:codec_members");

    private ItemMatcherCodecGameTests() {}

    @GameTest(template = "empty16")
    public static void symbolicInputHasNoPlaceholderAndExportsOnlyItsMatcher(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var source = RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,
                 "inputs":[{"ingredient":{"kind":"tag","id":"typed_test:codec_members"},
                            "amount":4,"allocation":"single_key"}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject(), registries);
        var row = source.resources().get(RecipeResourceDefinitions.ITEM).inputs().getFirst();
        helper.assertTrue(
                row.ingredientStack().isEmpty() && row.displayStack().isEmpty(),
                "An unresolved tag must not invent an execution or display item");
        var encoded = RecipeResourceDefinitions.CODEC.codec()
                .encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), source.resources()).getOrThrow()
                .getAsJsonObject();
        var encodedRow = encoded.getAsJsonArray("inputs").get(0).getAsJsonObject();
        helper.assertTrue(
                encodedRow.has("ingredient") && !encodedRow.has("stack") && !encodedRow.has("match"),
                "A matcher input must export exactly one matching authority");
        var copy = MachineRecipeCompiler.capture(source, registries);
        helper.assertTrue(copy.resources().equals(source.resources()), "Component capture changed the source declaration");
        var resolved = RecipeItemMatcherCompilation
                .resolve(copy, new RecipeAdapterTags(Map.of(TAG, List.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS))));
        var recipe = MachineRecipeCompiler.compile(resolved);
        helper.assertTrue(
                recipe.inputs().getFirst().ingredientStack().is(Items.BIRCH_PLANKS),
                "Staged display prototype must derive from canonical authoritative members");
        helper.assertValueEqual(
                recipe.inputs().getFirst().allocation(),
                ItemAllocationMode.SINGLE_KEY,
                "Allocation policy survives symbolic staging");
        var nbtOps = registries.createSerializationContext(NbtOps.INSTANCE);
        var frozen = MachineRecipe.CODEC.codec().encodeStart(nbtOps, recipe).getOrThrow();
        helper.assertTrue(
                recipe.sameDefinition(MachineRecipe.CODEC.codec().parse(nbtOps, frozen).getOrThrow()),
                "Native NBT codec changed staged matcher semantics");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineRecipe.STREAM_CODEC.encode(buffer, recipe);
            helper.assertValueEqual(buffer.getByte(0), (byte) 22, "Recipe wire version");
            helper.assertTrue(
                    recipe.sameDefinition(MachineRecipe.STREAM_CODEC.decode(buffer)) && buffer.readableBytes() == 0,
                    "Wire round trip changed staged member identity or allocation");
        } finally {
            buffer.release();
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void itemRowCodecRejectsDualMatchingAuthoritiesAndWire21(GameTestHelper helper) {
        var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
        for (String legacy : List.of("\"stack\":{\"id\":\"minecraft:dirt\"}", "\"match\":\"exact\"")) {
            boolean rejected = false;
            try {
                ItemAmount.CODEC
                        .parse(
                                ops,
                                JsonParser.parseString(
                                        "{\"amount\":1," + legacy + ",\"ingredient\":{\"kind\":\"item\",\"id\":\"minecraft:dirt\"}}"))
                        .getOrThrow();
            } catch (RuntimeException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "Direct item row codec accepted conflicting matching authorities");
        }
        var row = new ItemAmount(new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:dirt")), 2, 1, "");
        helper.assertTrue(row.matcher().orElseThrow().matches(new ItemStack(Items.DIRT)), "Java matcher constructor");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            buffer.writeVarInt(21);
            boolean rejected = false;
            try {
                MachineRecipe.STREAM_CODEC.decode(buffer);
            } catch (DecoderException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "Wire21 must be rejected after the native matcher format changes");
        } finally {
            buffer.release();
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void componentCaptureIncludesNonDisplayExactMembers(GameTestHelper helper) {
        var name = Component.literal("captured");
        var stack = new ItemStack(Items.IRON_INGOT);
        stack.set(DataComponents.CUSTOM_NAME, name);
        var matcher = new ItemInputMatcher.AnyOf(
                List.of(
                        new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:dirt")),
                        new ItemInputMatcher.Exact(RecipeStackPrototype.of(Optional.of(stack), Optional.empty()))));
        var registries = helper.getLevel().registryAccess();
        var row = new ItemAmount(matcher, 1, 1, "").capture(registries);
        var choice = new IngredientArrayData.Choice(
                "item",
                Optional.of(new ItemStack(Items.DIRT)),
                Optional.empty(),
                Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of()).withMatcher(matcher).capture(registries);
        name.append(" changed after capture");
        for (var captured : List.of(row.matcher().orElseThrow(), choice.ingredient().orElseThrow())) {
            var exact = (ItemInputMatcher.Exact) ((ItemInputMatcher.AnyOf) captured).values().get(1);
            helper.assertValueEqual(
                    exact.prototype().item().orElseThrow().get(DataComponents.CUSTOM_NAME).getString(),
                    "captured",
                    "Non-display exact component was detached from the caller's mutable component");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void decodedMatcherCodecsDetachMutableNames(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        assertDecodedMatcherNames(helper, registries.createSerializationContext(JsonOps.INSTANCE));
        assertDecodedMatcherNames(helper, registries.createSerializationContext(NbtOps.INSTANCE));
        helper.succeed();
    }

    private static <T> void assertDecodedMatcherNames(GameTestHelper helper, DynamicOps<T> ops) {
        var original = new ItemStack(Items.IRON_INGOT);
        original.set(DataComponents.CUSTOM_NAME, Component.literal("captured"));
        var renamed = new ItemStack(Items.IRON_INGOT);
        renamed.set(DataComponents.CUSTOM_NAME, Component.literal("captured changed"));
        var exact = new ItemInputMatcher.Exact(original);
        for (var source : List.of(
                exact,
                new ItemInputMatcher.AnyOf(
                        List.of(exact, new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:dirt")))))) {
            var matcher = ItemInputMatcher.CODEC.parse(ops, ItemInputMatcher.CODEC.encodeStart(ops, source).getOrThrow())
                    .getOrThrow();
            ((MutableComponent) matcher.candidates().getFirst().get(DataComponents.CUSTOM_NAME)).append(" changed");
            helper.assertTrue(
                    matcher.matches(original) && !matcher.matches(renamed),
                    "Decoded matcher candidate components must not change authoritative matching");
            var choice = new IngredientArrayData.Choice(
                    "item",
                    Optional.of(original),
                    Optional.empty(),
                    Optional.empty(),
                    1,
                    1,
                    Optional.empty(),
                    List.of()).withMatcher(source);
            var decoded = IngredientArrayData.Choice.CODEC
                    .parse(ops, IngredientArrayData.Choice.CODEC.encodeStart(ops, choice).getOrThrow()).getOrThrow();
            ((MutableComponent) decoded.item().orElseThrow().get(DataComponents.CUSTOM_NAME)).append(" changed");
            helper.assertTrue(
                    decoded.itemMatcher().matches(original) && !decoded.itemMatcher().matches(renamed),
                    "Decoded ingredient choice display components must not change authoritative matching");
            helper.assertValueEqual(
                    decoded.item().orElseThrow().get(DataComponents.CUSTOM_NAME).getString(),
                    "captured",
                    "Each decoded choice view must have private mutable components");
        }
    }
}
