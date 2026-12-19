package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.mojang.serialization.JsonOps;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.util.NbtText;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.StringTag;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Declaration bounds are independent: business alternatives do not cap symbolic
 * matcher members.
 */
class RecipeDeclarationBoundsTest {
  private static final ResourceLocation TAG = ResourceLocation.parse("mmcece_test:bounds");

  @Test
  void longRecipeAndCatalystTooltipsKeepTheirLogicalLinesAcrossBinaryNbt() {
    var lines = new java.util.ArrayList<>(Collections.nCopies(65, "x".repeat(513)));
    lines.add("长".repeat(21844) + "🚀" + "说明".repeat(20000));
    var options = new RecipeScriptOptions(lines, List.of());
    var tag = (CompoundTag) RecipeScriptOptions.CODEC.codec().encodeStart(NbtOps.INSTANCE, options).getOrThrow();
    var groups = new ListTag();
    var group = new CompoundTag();
    var descriptions = new ListTag();
    descriptions.add(StringTag.valueOf(lines.getLast()));
    group.put("tooltips", descriptions);
    groups.add(group);
    tag.put("ingredient_arrays", groups);
    var buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
    try {
      MachineRecipeJson.transformTooltipLines(tag, NbtText::encodeLines);
      buffer.writeNbt(tag);
      var restored = buffer.readNbt();
      MachineRecipeJson.transformTooltipLines(restored, NbtText::decodeLines);
      assertEquals(options, RecipeScriptOptions.CODEC.codec().parse(NbtOps.INSTANCE, restored).getOrThrow());
      assertEquals(
          descriptions,
          restored.getList("ingredient_arrays", Tag.TAG_COMPOUND).getCompound(0).get("tooltips"));
    } finally {
      buffer.release();
    }
    assertThrows(IllegalArgumentException.class, () -> new RecipeScriptOptions(List.of("a\nb"), List.of()));
    assertEquals(513, new RecipeExecutionOptions("", 513).maxThreads());
    assertThrows(IllegalArgumentException.class, () -> new RecipeExecutionOptions("", -1));
  }

  @Test
  void javaAndJsonAcceptAdditionalGroups() {
    var group = new IngredientArrayData.Group(List.of(chemicalChoice(1)), 1, false, "");
    assertEquals(64, new IngredientArrayData(Collections.nCopies(64, group)).inputs().size());
    assertEquals(65, new IngredientArrayData(Collections.nCopies(65, group)).inputs().size());
    var groups = new JsonArray();
    for (int index = 0; index < 64; index++) {
      groups.add(groupJson(1));
    }
    assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups));
    groups.add(groupJson(1));
    assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups));
  }

  @Test
  void additionalDirectRowsAreValidatedInBothDirections() {
    for (var field : List.of("inputs", "outputs")) {
      var recipe = recipe();
      var rows = new JsonArray();
      for (int index = 0; index < 256; index++) {
        rows.add(JsonParser.parseString("{\"stack\":{\"id\":\"minecraft:iron_ingot\"},\"amount\":1}"));
      }
      recipe.add(field, rows);
      assertDoesNotThrow(() -> MachineRecipeJson.validate(recipe), field);
      rows.add(rows.get(0).deepCopy());
      assertDoesNotThrow(() -> MachineRecipeJson.validate(recipe), field);
      rows.get(256).getAsJsonObject().addProperty("amount", 0);
      assertThrows(RuntimeException.class, () -> MachineRecipeJson.validate(recipe), field);
    }
  }

  @Test
  void largeNonuniformChoicesStayInListForm() {
    var choices = IntStream.rangeClosed(1, 257).mapToObj(RecipeDeclarationBoundsTest::chemicalChoice).toList();
    assertEquals(257, new IngredientArrayData.Group(choices, 1, false, "").alternatives().size());
    var groups = new JsonArray();
    groups.add(groupJson(256));
    assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups));
    groups.set(0, groupJson(257));
    assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups));
    groups.set(0, groupJson(0));
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(groups));
  }

  @Test
  void compressedUniformItemsUseContentInsteadOfSize() {
    for (int total : List.of(2, 256, 257, 16_385)) {
      var groups = uniformGroups(total);
      assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups), "members=" + total);
    }
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(uniformGroups(1)));
    var mixedRule = uniformGroups(257);
    mixedRule.get(0).getAsJsonObject().getAsJsonObject("alternatives").getAsJsonObject("first")
        .addProperty("match", "exact");
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(mixedRule));
  }

  @Test
  void largeTagSnapshotsRoundTrip() {
    for (int size : List.of(257, 16_385)) {
      var source = new ItemInputMatcher.Tag(TAG, ids(size));
      assertEquals(size, source.members().size());
      assertEquals(source, roundTrip(source));
    }
  }

  @Test
  void largeUnionsRoundTrip() {
    for (int size : List.of(257, 16_385)) {
      var source = new ItemInputMatcher.AnyOf(itemMatchers(size));
      assertEquals(size, source.values().size());
      assertEquals(source, roundTrip(source));
    }
    assertThrows(IllegalArgumentException.class, () -> new ItemInputMatcher.AnyOf(List.of()));
  }

  @Test
  void nestedUnionFlattensLargeTagAndRetainsDistinctMembers() {
    var tag = new ItemInputMatcher.Tag(TAG, ids(16_385));
    var finalItem = new ItemInputMatcher.ItemId(ResourceLocation.parse("mmcece_test:last_member"));
    var inner = new ItemInputMatcher.AnyOf(List.of(tag, finalItem));
    var outer = new ItemInputMatcher.AnyOf(List.of(inner, finalItem));
    assertEquals(2, outer.values().size(), "Nested OR flattening and duplicate leaves retain one business matcher");
    assertEquals(outer, roundTrip(outer));
    var extended = new ItemInputMatcher.AnyOf(
        List.of(outer, new ItemInputMatcher.ItemId(ResourceLocation.parse("mmcece_test:extra_member"))));
    assertEquals(3, extended.values().size());
  }

  @Test
  void typedSearchExpressionKeepsDepthProtectionAndAllChildren() {
    RecipeSearchCondition atLimit = new RecipeSearchCondition.EnergyPort(
        new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""));
    for (int depth = 1; depth < RecipeSearchBinding.MAX_CONDITION_DEPTH; depth++) {
      atLimit = depth % 2 == 0 ? RecipeSearchCondition.all(List.of(atLimit)) : RecipeSearchCondition
          .any(List.of(atLimit));
    }
    var valid = atLimit;
    assertEquals(1, new RecipeSearchBinding(valid).requiredEnergyPorts().size());
    var tooDeep = RecipeSearchCondition.all(List.of(valid));
    assertThrows(IllegalArgumentException.class, () -> new RecipeSearchBinding(tooDeep));
    var leaf = new RecipeSearchCondition.EnergyPort(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""));
    assertEquals(
        256,
        new RecipeSearchBinding(RecipeSearchCondition.any(Collections.nCopies(256, leaf))).requiredEnergyPorts()
            .size());
    assertEquals(
        257,
        new RecipeSearchBinding(RecipeSearchCondition.any(Collections.nCopies(257, leaf))).requiredEnergyPorts()
            .size());
  }
  @Test
  void toolAndCallbackBindingsUseTheActualDirectionAndRow() {
    var root = recipe();
    var inputs = root.getAsJsonArray("inputs");
    while (inputs.size() < 257) {
      inputs.add(inputs.get(0).deepCopy());
    }
    root.add("item_callbacks", JsonParser.parseString("""
        [{"io":"input","row":256,"checker":"kubejs:check","modifiers":["kubejs:edit"]}]
        """));
    root.add("item_payments", JsonParser.parseString("""
        {"tools":[{"row":256,"durability":1}]}
        """));
    assertDoesNotThrow(() -> MachineRecipeJson.validate(root));
    var callback = root.getAsJsonArray("item_callbacks").get(0).getAsJsonObject();
    callback.addProperty("row", 257);
    assertThrows(RuntimeException.class, () -> MachineRecipeJson.validate(root));
    callback.addProperty("row", 256);
    var tools = root.getAsJsonObject("item_payments").getAsJsonArray("tools");
    tools.add(tools.get(0).deepCopy());
    assertThrows(RuntimeException.class, () -> MachineRecipeJson.validate(root));
    tools.remove(1);
    tools.get(0).getAsJsonObject().addProperty("row", 257);
    assertThrows(RuntimeException.class, () -> MachineRecipeJson.validate(root));
    tools.get(0).getAsJsonObject().addProperty("row", 4294967296L);
    assertThrows(RuntimeException.class, () -> MachineRecipeJson.validate(root));
  }

  @Test
  void environmentAndConstellationListsRoundTrip() {
    var locations = ids(17);
    var rows = new java.util.ArrayList<EnvironmentRequirement>();
    rows.add(new EnvironmentRequirement.Dimension(locations));
    rows.add(new EnvironmentRequirement.Biome(locations));
    for (int index = 0; index < 15; index++) {
      rows.add(new EnvironmentRequirement.Altitude(index, 100));
    }
    var environment = new EnvironmentRecipeData(rows);
    var codec = EnvironmentRecipeData.CODEC.codec();
    assertEquals(
        environment,
        codec.parse(JsonOps.INSTANCE, codec.encodeStart(JsonOps.INSTANCE, environment).getOrThrow()).getOrThrow());
    var stars = new ConstellationRecipeData(locations);
    var starCodec = ConstellationRecipeData.CODEC.codec();
    assertEquals(
        stars,
        starCodec.parse(JsonOps.INSTANCE, starCodec.encodeStart(JsonOps.INSTANCE, stars).getOrThrow()).getOrThrow());
    assertThrows(IllegalArgumentException.class, () -> new EnvironmentRequirement.MoonPhase(List.of(8)));
  }

  @Test
  void bufferedAndKeyedRowsKeepEverySelector() {
    var amounts = IntStream.range(0, 65).mapToObj(i -> new BufferedAmountRecipeData.Amount(i + 1, "s" + i)).toList();
    var rows = BufferedAmountRecipeData.ROWS;
    assertEquals(
        amounts,
        rows.parse(JsonOps.INSTANCE, rows.encodeStart(JsonOps.INSTANCE, amounts).getOrThrow()).getOrThrow());
    var keyed = amounts.stream().map(row -> new KeyedAmountRecipeData.Amount(TAG, row.amount(), row.selector()))
        .toList();
    var data = new KeyedAmountRecipeData(keyed, keyed);
    var codec = KeyedAmountRecipeData.codec("sample").codec();
    assertEquals(
        data,
        codec.parse(JsonOps.INSTANCE, codec.encodeStart(JsonOps.INSTANCE, data).getOrThrow()).getOrThrow());
  }

  private static IngredientArrayData.Choice chemicalChoice(long amount) {
    return new IngredientArrayData.Choice(
        "chemical",
        Optional.empty(),
        Optional.empty(),
        Optional.of(ResourceLocation.parse("mekanism:hydrogen")),
        amount,
        1,
        Optional.empty(),
        List.of());
  }

  private static JsonObject groupJson(int alternatives) {
    var group = new JsonObject();
    var values = new JsonArray();
    for (int index = 0; index < alternatives; index++) {
      values.add(
          JsonParser.parseString(
              "{\"resource\":\"chemical\",\"chemical\":\"mekanism:hydrogen\",\"amount\":" + (index + 1) + "}"));
    }
    group.add("alternatives", values);
    return group;
  }

  private static JsonArray uniformGroups(int total) {
    var group = new JsonObject();
    var uniform = new JsonObject();
    uniform.add(
        "first",
        JsonParser.parseString(
            "{\"resource\":\"item\",\"item\":{\"id\":\"minecraft:iron_ingot\"},\"amount\":1,\"match\":\"item\"}"));
    var remaining = new JsonArray();
    for (int index = 1; index < total; index++) {
      remaining.add("mmcece_test:member_" + index);
    }
    uniform.add("remaining_items", remaining);
    group.add("alternatives", uniform);
    var groups = new JsonArray();
    groups.add(group);
    return groups;
  }

  private static List<ResourceLocation> ids(int size) {
    return IntStream.range(0, size)
        .mapToObj(index -> ResourceLocation.fromNamespaceAndPath("mmcece_test", "member_" + index)).toList();
  }

  private static List<ItemInputMatcher> itemMatchers(int size) {
    return ids(size).stream().<ItemInputMatcher>map(ItemInputMatcher.ItemId::new).toList();
  }

  private static ItemInputMatcher roundTrip(ItemInputMatcher source) {
    var encoded = ItemInputMatcher.CODEC.encodeStart(JsonOps.INSTANCE, source).getOrThrow();
    return ItemInputMatcher.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
  }

  private static JsonObject recipe() {
    return JsonParser.parseString("""
        {"type":"mmcece:machine","machine":"mmcece:processor","duration":20,
         "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":1}],
         "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}]}
        """).getAsJsonObject();
  }
}
