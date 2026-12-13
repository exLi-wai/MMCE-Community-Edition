package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.mojang.serialization.JsonOps;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Declaration bounds are independent: business alternatives do not cap symbolic matcher members. */
class RecipeDeclarationBoundsTest {
  private static final ResourceLocation TAG = ResourceLocation.parse("mmcece_test:bounds");

  @Test
  void exactlySixtyFourGroupsAreAcceptedByJavaAndJsonButTheNextGroupIsRejected() {
    var group = new IngredientArrayData.Group(List.of(chemicalChoice()), 1, false, "");
    assertEquals(64, new IngredientArrayData(Collections.nCopies(64, group)).inputs().size());
    assertThrows(IllegalArgumentException.class, () -> new IngredientArrayData(Collections.nCopies(65, group)));
    var groups = new JsonArray();
    for (int index = 0; index < 64; index++) {
      groups.add(groupJson(1));
    }
    assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups));
    groups.add(groupJson(1));
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(groups));
  }

  @Test
  void exactlyTwoHundredFiftySixDirectLogicalRowsAreAcceptedBeforeTheNextRowIsRejected() {
    for (var field : List.of("inputs", "outputs")) {
      var recipe = recipe();
      var rows = new JsonArray();
      for (int index = 0; index < MachineRecipeJson.MAX_DEMANDS; index++) {
        rows.add(JsonParser.parseString("{\"stack\":{\"id\":\"minecraft:iron_ingot\"},\"amount\":1}"));
      }
      recipe.add(field, rows);
      assertDoesNotThrow(() -> MachineRecipeJson.validate(recipe), field);
      rows.add(rows.get(0).deepCopy());
      assertThrows(RuntimeException.class, () -> MachineRecipeJson.validate(recipe), field);
    }
  }

  @Test
  void businessChoicesKeepTheirOwnTwoHundredFiftySixLimit() {
    var choices = Collections.nCopies(256, chemicalChoice());
    assertEquals(256, new IngredientArrayData.Group(choices, 1, false, "").alternatives().size());
    assertThrows(IllegalArgumentException.class,
        () -> new IngredientArrayData.Group(Collections.nCopies(257, chemicalChoice()), 1, false, ""));
    var groups = new JsonArray();
    groups.add(groupJson(256));
    assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups));
    groups.set(0, groupJson(257));
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(groups));
  }

  @Test
  void compressedUniformItemShapeSpansTwoHundredFiftySevenThroughSixteenThousandMembers() {
    for (int total : List.of(257, 16_384)) {
      var groups = uniformGroups(total);
      assertDoesNotThrow(() -> RecipeIngredientArrayResolution.validate(groups), "members=" + total);
    }
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(uniformGroups(256)));
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(uniformGroups(16_385)));
    var mixedRule = uniformGroups(257);
    mixedRule.get(0).getAsJsonObject().getAsJsonObject("alternatives").getAsJsonObject("first").addProperty("match", "exact");
    assertThrows(IllegalArgumentException.class, () -> RecipeIngredientArrayResolution.validate(mixedRule));
  }

  @Test
  void tagSnapshotJavaAndCodecAcceptBothLargeBoundariesAndRejectOneMemberTooMany() {
    for (int size : List.of(257, ItemInputMatcher.MAX_MEMBERS)) {
      var source = new ItemInputMatcher.Tag(TAG, ids(size));
      assertEquals(size, source.members().size());
      assertEquals(source, roundTrip(source));
    }
    assertThrows(IllegalArgumentException.class, () -> new ItemInputMatcher.Tag(TAG, ids(ItemInputMatcher.MAX_MEMBERS + 1)));
    var oversized = new JsonObject();
    oversized.addProperty("kind", "tag");
    oversized.addProperty("id", TAG.toString());
    var members = new JsonArray();
    ids(ItemInputMatcher.MAX_MEMBERS + 1).forEach(id -> members.add(id.toString()));
    oversized.add("members", members);
    assertThrows(RuntimeException.class, () -> ItemInputMatcher.CODEC.parse(JsonOps.INSTANCE, oversized).getOrThrow());
  }

  @Test
  void anyOfJavaAndCodecKeepTheLargeMemberBoundaryIndependentOfBusinessChoices() {
    for (int size : List.of(257, ItemInputMatcher.MAX_MEMBERS)) {
      var source = new ItemInputMatcher.AnyOf(itemMatchers(size));
      assertEquals(size, source.values().size());
      assertEquals(source, roundTrip(source));
    }
    assertThrows(IllegalArgumentException.class, () -> new ItemInputMatcher.AnyOf(itemMatchers(ItemInputMatcher.MAX_MEMBERS + 1)));
    var oversized = new JsonObject();
    oversized.addProperty("kind", "any_of");
    var values = new JsonArray();
    for (var id : ids(ItemInputMatcher.MAX_MEMBERS + 1)) {
      var child = new JsonObject();
      child.addProperty("kind", "item");
      child.addProperty("id", id.toString());
      values.add(child);
    }
    oversized.add("values", values);
    assertThrows(RuntimeException.class, () -> ItemInputMatcher.CODEC.parse(JsonOps.INSTANCE, oversized).getOrThrow());
  }

  @Test
  void tagExpansionAndNestedUnionCannotEvadeTheCombinedMemberBound() {
    var tag = new ItemInputMatcher.Tag(TAG, ids(ItemInputMatcher.MAX_MEMBERS - 1));
    var finalItem = new ItemInputMatcher.ItemId(ResourceLocation.parse("mmcece_test:last_member"));
    var inner = new ItemInputMatcher.AnyOf(List.of(tag, finalItem));
    var outer = new ItemInputMatcher.AnyOf(List.of(inner, finalItem));
    assertEquals(2, outer.values().size(), "Nested OR flattening and duplicate leaves retain one business matcher");
    assertEquals(outer, roundTrip(outer));
    assertThrows(IllegalArgumentException.class, () -> new ItemInputMatcher.AnyOf(List.of(
        outer, new ItemInputMatcher.ItemId(ResourceLocation.parse("mmcece_test:overflow_member")))));
  }

  @Test
  void typedSearchExpressionKeepsThirtyTwoNodeDepthAndTwoHundredFiftySixChildrenBounds() {
    RecipeSearchCondition atLimit = new RecipeSearchCondition.EnergyPort(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""));
    for (int depth = 1; depth < RecipeSearchBinding.MAX_CONDITION_DEPTH; depth++) {
      atLimit = depth % 2 == 0 ? RecipeSearchCondition.all(List.of(atLimit)) : RecipeSearchCondition.any(List.of(atLimit));
    }
    var valid = atLimit;
    assertEquals(1, new RecipeSearchBinding(valid).requiredEnergyPorts().size());
    var tooDeep = RecipeSearchCondition.all(List.of(valid));
    assertThrows(IllegalArgumentException.class, () -> new RecipeSearchBinding(tooDeep));
    var leaf = new RecipeSearchCondition.EnergyPort(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""));
    assertEquals(256, new RecipeSearchBinding(RecipeSearchCondition.any(Collections.nCopies(256, leaf))).requiredEnergyPorts().size());
    assertThrows(IllegalArgumentException.class, () -> RecipeSearchCondition.any(Collections.nCopies(257, leaf)));
  }

  private static IngredientArrayData.Choice chemicalChoice() {
    return new IngredientArrayData.Choice("chemical", Optional.empty(), Optional.empty(),
        Optional.of(ResourceLocation.parse("mekanism:hydrogen")), 1, 1, Optional.empty(), List.of());
  }

  private static JsonObject groupJson(int alternatives) {
    var group = new JsonObject();
    var values = new JsonArray();
    for (int index = 0; index < alternatives; index++) {
      values.add(JsonParser.parseString("{\"resource\":\"chemical\",\"chemical\":\"mekanism:hydrogen\",\"amount\":1}"));
    }
    group.add("alternatives", values);
    return group;
  }

  private static JsonArray uniformGroups(int total) {
    var group = new JsonObject();
    var uniform = new JsonObject();
    uniform.add("first", JsonParser.parseString("{\"resource\":\"item\",\"item\":{\"id\":\"minecraft:iron_ingot\"},\"amount\":1,\"match\":\"item\"}"));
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
    return IntStream.range(0, size).mapToObj(index -> ResourceLocation.fromNamespaceAndPath("mmcece_test", "member_" + index)).toList();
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
