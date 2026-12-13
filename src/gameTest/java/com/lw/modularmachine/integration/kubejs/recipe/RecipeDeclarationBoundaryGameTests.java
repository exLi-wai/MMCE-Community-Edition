package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.machine.recipe.ingredient.RecipeItemIngredients;
import com.mojang.serialization.JsonOps;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Runtime-only native/KubeJS entry points complement the pure declaration and
 * matcher codec boundaries.
 */
@GameTestHolder("mmcece_declaration_boundaries")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = "mmcece")
public final class RecipeDeclarationBoundaryGameTests {
  private static final List<Item> BOUNDARY_ITEMS = new ArrayList<>();

  private RecipeDeclarationBoundaryGameTests() {
  }

  @SubscribeEvent
  public static void registerBoundaryItems(RegisterEvent event) {
    if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
        .contains("mmcece_declaration_boundaries")) {
      return;
    }
    // Only this isolated namespace needs enough distinct registered items for
    // the native byNameCodec; synthetic IDs alone would not test that path.
    event.register(Registries.ITEM, registry -> {
      for (int index = 0; index <= IngredientArrayData.MAX_UNIFORM_ITEMS; index++) {
        var item = new Item(new Item.Properties());
        registry.register(ResourceLocation.fromNamespaceAndPath("mmcece", "test_declaration_member_" + index), item);
        BOUNDARY_ITEMS.add(item);
      }
    });
  }

  @GameTest(template = "empty16")
  public static void native_and_kubejs_accept_depth_sixteen_and_reject_seventeen(GameTestHelper helper) {
    var registries = helper.getLevel().registryAccess();
    var atLimit = nested(16);
    var captured = RecipeItemIngredients.capture(atLimit);
    helper.assertTrue(
        captured instanceof ItemInputMatcher.ItemId && captured.matches(new ItemStack(Items.IRON_INGOT)),
        "The actual depth-sixteen native compound retains its leaf matcher");
    var group = KubeJSIngredientArrayBuilder.newBuilder().addIngredient(atLimit, (Number) 1).snapshot(registries);
    helper.assertTrue(
        group.alternatives().size() == 1 && group.alternatives().getFirst().itemMatcher().equals(captured),
        "The KubeJS input builder shares the accepted native depth-sixteen conversion");
    boolean nativeRejected = false;
    try {
      RecipeItemIngredients.capture(nested(17));
    } catch (IllegalArgumentException expected) {
      nativeRejected = true;
    }
    helper.assertTrue(nativeRejected, "A native depth-seventeen compound must reject explicitly");
    boolean scriptRejected = false;
    try {
      KubeJSIngredientArrayBuilder.newBuilder().addIngredient(nested(17), (Number) 1).snapshot(registries);
    } catch (IllegalArgumentException expected) {
      scriptRejected = true;
    }
    helper.assertTrue(scriptRejected, "KubeJS must not bypass the native depth-seventeen rejection");
    helper.succeed();
  }

  @GameTest(template = "empty16")
  public static void kubejs_business_choice_boundary_is_distinct_from_large_matcher_members(GameTestHelper helper) {
    var primer = KubeJSIngredientArrayBuilder.newBuilder();
    for (int index = 0; index < IngredientArrayData.MAX_ALTERNATIVES; index++) {
      primer.addIngredient(new ItemStack(Items.IRON_INGOT));
    }
    var registries = helper.getLevel().registryAccess();
    var group = primer.snapshot(registries);
    helper.assertValueEqual(
        group.alternatives().size(),
        256,
        "KubeJS must preserve every one of the 256 business choices");
    var ops = registries.createSerializationContext(JsonOps.INSTANCE);
    var encoded = IngredientArrayData.Group.CODEC.encodeStart(ops, group).getOrThrow();
    var restored = IngredientArrayData.Group.CODEC.parse(ops, encoded).getOrThrow();
    helper.assertValueEqual(
        restored.alternatives().size(),
        256,
        "Native codec must preserve the full legal business-choice boundary");
    boolean rejected = false;
    try {
      primer.addIngredient(new ItemStack(Items.IRON_INGOT));
    } catch (IllegalArgumentException expected) {
      rejected = true;
    }
    helper.assertTrue(
        rejected && primer.snapshot(registries).alternatives().size() == 256,
        "KubeJS rejects the 257th business choice without truncating or replacing the accepted group");
    encoded.getAsJsonObject().getAsJsonArray("alternatives")
        .add(encoded.getAsJsonObject().getAsJsonArray("alternatives").get(0).deepCopy());
    boolean codecRejected = false;
    try {
      IngredientArrayData.Group.CODEC.parse(ops, encoded).getOrThrow();
    } catch (RuntimeException expected) {
      codecRejected = true;
    }
    helper.assertTrue(codecRejected, "Native list-form codec cannot accept 257 distinct business rows");
    var singleChoice = new IngredientArrayData.Group(List.of(uniformChoice(Items.IRON_INGOT)), 1, false, "");
    var arrays = new IngredientArrayData(Collections.nCopies(IngredientArrayData.MAX_GROUPS, singleChoice));
    var encodedGroups = IngredientArrayData.CODEC.encodeStart(ops, arrays).getOrThrow();
    helper.assertValueEqual(
        IngredientArrayData.CODEC.parse(ops, encodedGroups).getOrThrow().inputs().size(),
        IngredientArrayData.MAX_GROUPS,
        "The native registry-backed codec preserves all 64 input groups");
    encodedGroups.getAsJsonArray().add(encodedGroups.getAsJsonArray().get(0).deepCopy());
    requireRejected(
        helper,
        () -> IngredientArrayData.CODEC.parse(ops, encodedGroups).getOrThrow(),
        "The native codec rejects a 65th input group without changing the accepted declaration");
    helper.assertValueEqual(
        arrays.inputs().size(),
        IngredientArrayData.MAX_GROUPS,
        "A rejected decode cannot partially replace the accepted immutable groups");
    helper.succeed();
  }

  @GameTest(template = "empty16")
  public static void two_hundred_fifty_seven_real_registered_items_remain_one_kubejs_choice(GameTestHelper helper) {
    var items = BuiltInRegistries.ITEM.stream().filter(item -> item != Items.AIR).limit(257).toList();
    helper.assertValueEqual(
        items.size(),
        257,
        "Use actual registered native items, without adding synthetic registry entries");
    var ingredient = Ingredient.of(items.stream().map(ItemStack::new).toArray(ItemStack[]::new));
    var captured = RecipeItemIngredients.capture(ingredient);
    helper.assertTrue(
        captured instanceof ItemInputMatcher.AnyOf union && union.values().size() == 257,
        "Native ingredient conversion must retain 257 authoritative OR leaves");
    var group = KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient, (Number) 3)
        .snapshot(helper.getLevel().registryAccess());
    helper.assertTrue(
        group.alternatives().size() == 1
            && group.alternatives().getFirst().amount() == 3
            && group.alternatives().getFirst().itemMatcher().equals(captured),
        "A large native Ingredient is one business choice with an independent matcher-member count");
    var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
    var encoded = IngredientArrayData.Group.CODEC.encodeStart(ops, group).getOrThrow();
    var restored = IngredientArrayData.Group.CODEC.parse(ops, encoded).getOrThrow();
    helper.assertTrue(
        restored.alternatives().size() == 1 && restored.alternatives().getFirst().itemMatcher().equals(captured),
        "Native declaration codec must not flatten matcher members into bounded business choices");
    for (var item : items) {
      helper.assertTrue(
          restored.alternatives().getFirst().itemMatcher().matches(new ItemStack(item)),
          "A registry-backed member was lost across the KubeJS/native codec path: " + BuiltInRegistries.ITEM
              .getKey(item));
    }
    helper.succeed();
  }

  @GameTest(template = "empty16")
  public static void compressed_registered_items_round_trip_at_both_large_boundaries(GameTestHelper helper) {
    helper.assertValueEqual(
        BOUNDARY_ITEMS.size(),
        IngredientArrayData.MAX_UNIFORM_ITEMS + 1,
        "The isolated test namespace must register distinct native codec candidates");
    var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
    for (int size : List.of(257, IngredientArrayData.MAX_UNIFORM_ITEMS)) {
      var choices = BOUNDARY_ITEMS.subList(0, size).stream().map(RecipeDeclarationBoundaryGameTests::uniformChoice)
          .toList();
      var source = new IngredientArrayData.Group(choices, 1, false, "");
      var encoded = IngredientArrayData.Group.CODEC.encodeStart(ops, source).getOrThrow();
      var compressed = encoded.getAsJsonObject().getAsJsonObject("alternatives");
      helper.assertValueEqual(
          compressed.getAsJsonArray("remaining_items").size(),
          size - 1,
          "Large uniform alternatives must use the native compressed shape, members=" + size);
      var restored = IngredientArrayData.Group.CODEC.parse(ops, encoded).getOrThrow();
      helper.assertTrue(
          source.equals(restored),
          "Every distinct registered item and its input rule must survive, members=" + size);
      var rejected = encoded.deepCopy().getAsJsonObject();
      if (size == IngredientArrayData.MAX_UNIFORM_ITEMS) {
        rejected.getAsJsonObject("alternatives").getAsJsonArray("remaining_items")
            .add(BuiltInRegistries.ITEM.getKey(BOUNDARY_ITEMS.get(size)).toString());
        requireRejected(
            helper,
            () -> IngredientArrayData.Group.CODEC.parse(ops, rejected).getOrThrow(),
            "The compressed native codec rejects a 16385th distinct registered item");
      }
    }
    requireRejected(
        helper,
        () -> new IngredientArrayData.Group(
            BOUNDARY_ITEMS.stream().map(RecipeDeclarationBoundaryGameTests::uniformChoice).toList(),
            1,
            false,
            ""),
        "The Java declaration rejects a 16385th distinct registered item");
    helper.succeed();
  }

  @GameTest(template = "empty16")
  public static void registered_tag_and_native_union_keep_the_full_matcher_member_limit(GameTestHelper helper) {
    helper.assertValueEqual(
        BOUNDARY_ITEMS.size(),
        ItemInputMatcher.MAX_MEMBERS + 1,
        "The isolated test namespace must include the legal boundary and its next registered member");
    var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
    var items = BOUNDARY_ITEMS.subList(0, ItemInputMatcher.MAX_MEMBERS);
    var ingredient = Ingredient.of(items.stream().map(ItemStack::new).toArray(ItemStack[]::new));
    var captured = RecipeItemIngredients.capture(ingredient);
    helper.assertTrue(
        captured instanceof ItemInputMatcher.AnyOf union && union.values().size() == ItemInputMatcher.MAX_MEMBERS,
        "The native Ingredient must contain 16384 actual authoritative leaves, not 16384 recipe declarations");
    var group = KubeJSIngredientArrayBuilder.newBuilder().addIngredient(ingredient, (Number) 3)
        .snapshot(helper.getLevel().registryAccess());
    helper.assertTrue(
        group.alternatives().size() == 1 && group.alternatives().getFirst().itemMatcher().equals(captured),
        "A 16384-member native Ingredient remains one KubeJS business choice");
    var ids = items.stream().map(BuiltInRegistries.ITEM::getKey).toList();
    var tag = new ItemInputMatcher.Tag(ResourceLocation.parse("mmcece:test_declaration_snapshot"), ids);
    for (var matcher : List.of(captured, tag)) {
      var encoded = ItemInputMatcher.CODEC.encodeStart(ops, matcher).getOrThrow();
      var restored = ItemInputMatcher.CODEC.parse(ops, encoded).getOrThrow();
      helper.assertTrue(
          restored.equals(matcher),
          "Native matcher codec must preserve the complete registered member snapshot");
      helper.assertTrue(
          restored.matches(new ItemStack(items.getFirst()))
              && restored.matches(new ItemStack(items.getLast()))
              && !restored.matches(new ItemStack(BOUNDARY_ITEMS.get(ItemInputMatcher.MAX_MEMBERS))),
          "Both ends of the legal snapshot match while the registered overflow member remains excluded");
      var oversized = encoded.deepCopy().getAsJsonObject();
      if (matcher instanceof ItemInputMatcher.Tag) {
        oversized.getAsJsonArray("members")
            .add(BuiltInRegistries.ITEM.getKey(BOUNDARY_ITEMS.get(ItemInputMatcher.MAX_MEMBERS)).toString());
      } else {
        var extra = ItemInputMatcher.CODEC.encodeStart(
            ops,
            new ItemInputMatcher.ItemId(
                BuiltInRegistries.ITEM.getKey(BOUNDARY_ITEMS.get(ItemInputMatcher.MAX_MEMBERS))))
            .getOrThrow();
        oversized.getAsJsonArray("values").add(extra);
      }
      requireRejected(
          helper,
          () -> ItemInputMatcher.CODEC.parse(ops, oversized).getOrThrow(),
          "Native matcher codec rejects the 16385th registered tag/OR member");
    }
    var oversizedIngredient = Ingredient.of(BOUNDARY_ITEMS.stream().map(ItemStack::new).toArray(ItemStack[]::new));
    requireRejected(
        helper,
        () -> RecipeItemIngredients.capture(oversizedIngredient),
        "Native Ingredient capture rejects 16385 members");
    requireRejected(
        helper,
        () -> KubeJSIngredientArrayBuilder.newBuilder().addIngredient(oversizedIngredient, (Number) 1)
            .snapshot(helper.getLevel().registryAccess()),
        "KubeJS snapshot cannot bypass the native matcher member limit");
    helper.succeed();
  }

  private static IngredientArrayData.Choice uniformChoice(Item item) {
    return new IngredientArrayData.Choice(
        "item",
        Optional.of(new ItemStack(item)),
        Optional.empty(),
        Optional.empty(),
        3,
        1,
        Optional.empty(),
        List.of(),
        3,
        3,
        "item");
  }

  private static void requireRejected(GameTestHelper helper, Runnable action, String message) {
    boolean rejected = false;
    try {
      action.run();
    } catch (RuntimeException expected) {
      rejected = true;
    }
    helper.assertTrue(rejected, message);
  }

  private static Ingredient nested(int wrappers) {
    var ingredient = Ingredient.of(Items.IRON_INGOT);
    for (int depth = 0; depth < wrappers; depth++) {
      ingredient = new Ingredient(new CompoundIngredient(List.of(ingredient)));
    }
    return ingredient;
  }
}
