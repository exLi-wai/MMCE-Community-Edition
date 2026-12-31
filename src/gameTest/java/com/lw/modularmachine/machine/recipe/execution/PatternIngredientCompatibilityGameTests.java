package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class PatternIngredientCompatibilityGameTests {

    @GameTest(template = "empty16")
    public static void ingredientChoicesUseTheDeclaredSingleExecutionAmount(GameTestHelper helper) {
        var recipe = recipe(helper, """
                {"ingredient_arrays":[{"alternatives":[
                  {"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2,"match":"item","allocation":"single_key"},
                  {"resource":"item","item":{"id":"minecraft:gold_ingot"},"amount":2,"match":"item","allocation":"single_key"}]}]}
                """);
        var choices = List.of(new ItemStack(Items.IRON_INGOT), new ItemStack(Items.GOLD_INGOT));
        for (int index = 0; index < choices.size(); index++) {
            var stack = choices.get(index);
            var input = key(helper, stack);
            helper.assertTrue(matches(helper, recipe, "", Map.of(input, 2L)), "Each legal ingredient member matches");
            for (long amount : List.of(1L, 3L, 4L)) {
                helper.assertFalse(
                        matches(helper, recipe, "", Map.of(input, amount)),
                        "Wrong single execution quantity cannot be repaired by another delivery: " + amount + " of " + stack);
            }
            var selected = resolve(
                    helper,
                    recipe,
                    List.of(new RecipeIngredientArrayResolution.Selection(index, Optional.of(stack))));
            helper.assertTrue(
                    matches(helper, selected, "", Map.of(input, 2L)),
                    "Resolved runtime choice agrees with the declaration");
            helper.assertFalse(matches(helper, selected, "", Map.of(input, 1L)),
                    "A resolved choice cannot consume a second delivery to make up the shortfall");
        }
        helper.assertFalse(
                matches(helper, recipe, "", Map.of(key(helper, new ItemStack(Items.COPPER_INGOT)), 2L)),
                "An item outside the ingredient is rejected");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void overlappingRowsAndAlternativeGroupsUseOneCombinedDemand(GameTestHelper helper) {
        var recipe = recipe(helper, """
                {"inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":1}],
                 "ingredient_arrays":[
                  {"alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2},
                                   {"resource":"item","item":{"id":"minecraft:gold_ingot"},"amount":2}]},
                  {"alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":3},
                                   {"resource":"item","item":{"id":"minecraft:copper_ingot"},"amount":3}]}]}
                """);
        var iron = key(helper, new ItemStack(Items.IRON_INGOT));
        var copper = key(helper, new ItemStack(Items.COPPER_INGOT));
        helper.assertTrue(matches(helper, recipe, "", Map.of(iron, 6L)), "Fixed and selected iron rows are combined");
        helper.assertTrue(
                matches(helper, recipe, "", Map.of(iron, 3L, copper, 3L)),
                "Separate selected resources retain independent totals");
        helper.assertFalse(matches(helper, recipe, "", Map.of(iron, 5L)), "A partial overlap total is not a demand");
        helper.assertFalse(matches(helper, recipe, "", Map.of(iron, 12L)), "Two deliveries cannot change one demand");
        var selected = resolve(
                helper,
                recipe,
                List.of(
                        new RecipeIngredientArrayResolution.Selection(0, Optional.empty()),
                        new RecipeIngredientArrayResolution.Selection(0, Optional.empty())));
        helper.assertTrue(matches(helper, selected, "", Map.of(iron, 6L)), "Resolved overlapping rows keep the total");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void overlappingAlternativesCanReconsiderAnEarlierChoice(GameTestHelper helper) {
        var recipe = recipe(helper, """
                {"ingredient_arrays":[
                  {"alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2},
                                   {"resource":"item","item":{"id":"minecraft:gold_ingot"},"amount":2}]},
                  {"alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2},
                                   {"resource":"item","item":{"id":"minecraft:copper_ingot"},"amount":2}]}]}
                """);
        var iron = key(helper, new ItemStack(Items.IRON_INGOT));
        var gold = key(helper, new ItemStack(Items.GOLD_INGOT));
        helper.assertTrue(
                matches(helper, recipe, "", Map.of(iron, 2L, gold, 2L)),
                "Choosing gold in the first group leaves iron for the second group");
        helper.assertFalse(
                matches(helper, recipe, "", Map.of(iron, 2L, gold, 4L)),
                "One group cannot satisfy multiple copies of its alternative");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void selectorAndUnlistedResourceRulesStillApplyToIngredientChoices(GameTestHelper helper) {
        var recipe = recipe(helper, """
                {"inputs":[{"stack":{"id":"minecraft:gold_ingot"},"amount":3,"selector":"other"}],
                 "ingredient_arrays":[
                  {"selector":"feed","alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2}]},
                  {"selector":"other","alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":5}]}]}
                """);
        var iron = key(helper, new ItemStack(Items.IRON_INGOT));
        var gold = key(helper, new ItemStack(Items.GOLD_INGOT));
        helper.assertTrue(
                matches(helper, recipe, "feed", Map.of(iron, 2L)),
                "Other native resources may be supplied outside this pattern declaration");
        helper.assertTrue(matches(helper, recipe, "other", Map.of(iron, 5L, gold, 3L)), "Each selector has its own total");
        helper.assertFalse(matches(helper, recipe, "feed", Map.of(iron, 5L)), "Other selector cannot supply this amount");
        helper.assertFalse(matches(helper, recipe, "", Map.of(iron, 2L)), "Empty selector does not match a named selector");
        helper.assertFalse(
                matches(helper, recipe, "feed", Map.of(iron, 2L, gold, 3L)),
                "Every declared input must belong to this selector");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void ingredientMatchingCapturesComponentsWhileExactChoicesRequireThem(GameTestHelper helper) {
        var named = new ItemStack(Items.IRON_INGOT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("component prototype"));
        var plainKey = key(helper, new ItemStack(Items.IRON_INGOT));
        var namedKey = key(helper, named);
        var ingredient = recipe(helper, """
                {"ingredient_arrays":[{"alternatives":[
                  {"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2,"match":"item"}]}]}
                """);
        helper.assertTrue(matches(helper, ingredient, "", Map.of(namedKey, 2L)), "Ingredient accepts a component variant");
        var resolved = resolve(
                helper,
                ingredient,
                List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.of(named))));
        helper.assertTrue(matches(helper, resolved, "", Map.of(namedKey, 2L)), "Runtime freezes the supplied components");
        helper.assertFalse(matches(helper, resolved, "", Map.of(plainKey, 2L)), "Frozen input is an exact prototype");
        var exact = recipe(helper, """
                {"ingredient_arrays":[{"alternatives":[
                  {"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2}]}]}
                """);
        helper.assertTrue(matches(helper, exact, "", Map.of(plainKey, 2L)), "Exact choice accepts its own prototype");
        helper.assertFalse(matches(helper, exact, "", Map.of(namedKey, 2L)), "Exact choice rejects different components");
        var overlappingJson = JsonParser.parseString("""
                {"inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":1}],
                 "ingredient_arrays":[{"alternatives":[
                  {"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2,"match":"item"}]}]}
                """).getAsJsonObject();
        var registries = helper.getLevel().registryAccess();
        overlappingJson.getAsJsonArray("inputs").get(0).getAsJsonObject().add(
                "stack",
                ItemStack.SINGLE_ITEM_CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), named)
                        .getOrThrow());
        var overlapping = recipe(helper, overlappingJson.toString());
        helper.assertTrue(
                matches(helper, overlapping, "", Map.of(namedKey, 1L)),
                "Unlisted plain choice may be paid by ordinary storage alongside a fixed named input");
        var selectedPlain = resolve(
                helper,
                overlapping,
                List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.of(new ItemStack(Items.IRON_INGOT)))));
        helper.assertTrue(
                matches(helper, selectedPlain, "", Map.of(namedKey, 1L)),
                "Resolved plain choice preserves the separately declared named input quantity");
        var plainFixed = recipe(helper, """
                {"inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":1}],
                 "ingredient_arrays":[{"alternatives":[
                  {"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2,"match":"item"}]}]}
                """);
        helper.assertTrue(
                matches(helper, plainFixed, "", Map.of(plainKey, 1L)),
                "Ordinary storage may supply an unlisted component variant for an item-only choice");
        var selectedNamed = resolve(
                helper,
                plainFixed,
                List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.of(named))));
        helper.assertTrue(
                matches(helper, selectedNamed, "", Map.of(plainKey, 1L)),
                "Resolved named choice keeps the fixed plain input quantity separate");
        var sameKey = resolve(
                helper,
                plainFixed,
                List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.of(new ItemStack(Items.IRON_INGOT)))));
        helper.assertFalse(
                matches(helper, sameKey, "", Map.of(plainKey, 1L)),
                "A same-key branch cannot supplement one declared item with later deliveries");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void unsupportedGroupsStayRejectedAndExactOutputMatchingIsPreserved(GameTestHelper helper) {
        var item = "{\"resource\":\"item\",\"item\":{\"id\":\"minecraft:iron_ingot\"},\"amount\":2";
        var unsupported = List.of(
                "{\"chance\":0.5,\"alternatives\":[" + item + "}]}",
                "{\"alternatives\":[" + item + ",\"chance\":0.5}]}",
                "{\"optional\":true,\"alternatives\":[" + item + "}]}",
                "{\"alternatives\":[" + item + ",\"min_amount\":1,\"max_amount\":2}]}",
                "{\"alternatives\":[" + item + ",\"modifiers\":[\"typed_test:change\"]}]}",
                "{\"alternatives\":[" + item + ",\"checker\":\"typed_test:check\"}]}",
                "{\"alternatives\":[{\"resource\":\"fluid\",\"fluid\":{\"id\":\"minecraft:water\",\"amount\":1},\"amount\":2}]}",
                "{\"optional\":true,\"recipe_modifiers\":[{\"target\":\"duration\",\"io\":\"input\",\"operation\":\"multiply\",\"value\":2}],\"alternatives\":[" + item + "}]}");
        var iron = key(helper, new ItemStack(Items.IRON_INGOT));
        var copper = key(helper, new ItemStack(Items.COPPER_INGOT));
        for (var group : unsupported) {
            var recipe = recipe(
                    helper,
                    "{\"inputs\":[{\"stack\":{\"id\":\"minecraft:copper_ingot\"},\"amount\":1}],\"ingredient_arrays\":[" + group + "]}");
            helper.assertFalse(matches(helper, recipe, "", Map.of(copper, 1L)), "Unsupported group remains incompatible");
        }
        var exact = recipe(helper, """
                {"inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2}],
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1},
                            {"stack":{"id":"minecraft:gold_ingot"},"amount":3}]}
                """);
        var outputs = Map.of(key(helper, new ItemStack(Items.DIAMOND)), 1L, key(helper, new ItemStack(Items.EMERALD)), 99L);
        var pattern = pattern(helper, Map.of(iron, 2L), outputs);
        helper.assertTrue(matches(helper, exact, "", pattern), "Any one exact output match remains sufficient");
        helper.assertFalse(
                matches(
                        helper,
                        exact,
                        "",
                        pattern(helper, Map.of(iron, 2L), Map.of(key(helper, new ItemStack(Items.DIAMOND)), 2L))),
                "An output with the wrong amount does not match");
        var random = recipe(helper, """
                {"inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2}],
                 "random_item_outputs":[{"alternatives":[{"resource":"item","item":{"id":"minecraft:gold_ingot"},"amount":1}]}]}
                """);
        helper.assertFalse(matches(helper, random, "", Map.of(iron, 2L)), "Random outputs remain unsupported");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void ordinaryTagAndAnyOfMatchersUseTheDeclaredExactMember(GameTestHelper helper) {
        var tagRecipe = recipe(helper, """
                {"inputs":[{"ingredient":{"kind":"tag","id":"test:pattern_iron_gold",
                  "members":["minecraft:iron_ingot","minecraft:gold_ingot"]},"amount":2}]}
                """);
        var iron = key(helper, new ItemStack(Items.IRON_INGOT));
        var gold = key(helper, new ItemStack(Items.GOLD_INGOT));
        var diamond = key(helper, new ItemStack(Items.DIAMOND));
        helper.assertTrue(matches(helper, tagRecipe, "", Map.of(gold, 2L)), "A declared tag member can satisfy the sample");
        helper.assertFalse(
                matches(helper, tagRecipe, "", Map.of(diamond, 2L)),
                "An item outside the captured tag cannot satisfy it");

        var anyOfRecipe = recipe(helper, """
                {"inputs":[{"ingredient":{"kind":"any_of","values":[
                  {"kind":"item","id":"minecraft:iron_ingot"},
                  {"kind":"item","id":"minecraft:gold_ingot"}]},"amount":2}]}
                """);
        helper.assertTrue(
                matches(helper, anyOfRecipe, "", Map.of(iron, 2L)),
                "AnyOf can select a legal exact pattern member");
        helper.assertTrue(matches(helper, anyOfRecipe, "", Map.of(gold, 2L)), "AnyOf retains the other legal member");
        helper.assertFalse(
                matches(helper, anyOfRecipe, "", Map.of(diamond, 2L)),
                "AnyOf cannot invent an unmatched pattern key");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void ordinaryMixedMatcherSplitsAcrossExactPatternKeysButSingleKeyDoesNot(GameTestHelper helper) {
        var namedIron = new ItemStack(Items.IRON_INGOT);
        namedIron.set(DataComponents.CUSTOM_NAME, Component.literal("pattern variant"));
        var plainKey = key(helper, new ItemStack(Items.IRON_INGOT));
        var namedKey = key(helper, namedIron);
        var inputs = Map.of(plainKey, 2L, namedKey, 2L);
        var mixed = recipe(helper, """
                {"inputs":[{"ingredient":{"kind":"item","id":"minecraft:iron_ingot"},
                  "amount":4,"allocation":"mixed"}]}
                """);
        helper
                .assertTrue(matches(helper, mixed, "", inputs), "A mixed row may split its amount across matching exact keys");
        var single = recipe(helper, """
                {"inputs":[{"ingredient":{"kind":"item","id":"minecraft:iron_ingot"},
                  "amount":4,"allocation":"single_key"}]}
                """);
        helper.assertFalse(matches(helper, single, "", inputs), "A single_key row cannot divide its amount across keys");
        helper.assertTrue(
                matches(helper, single, "", Map.of(plainKey, 4L)),
                "A single_key row can use one matching exact key");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void ordinaryMatchersAndIngredientGroupsShareOnePatternVector(GameTestHelper helper) {
        var plainKey = key(helper, new ItemStack(Items.IRON_INGOT));
        var recipe = recipe(helper, """
                {"inputs":[{"ingredient":{"kind":"any_of","values":[
                  {"kind":"exact","stack":{"id":"minecraft:iron_ingot"}}]},
                  "amount":2,"allocation":"mixed"}],
                 "ingredient_arrays":[{"alternatives":[
                  {"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":1}]}]}
                """);
        helper.assertFalse(
                matches(helper, recipe, "", Map.of(plainKey, 2L)),
                "The exact ordinary row and group cannot be proven in separate underdeclared totals");
        helper.assertTrue(
                matches(helper, recipe, "", Map.of(plainKey, 3L)),
                "The unified vector combines fixed matcher and group costs exactly once");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void exactAnyOfOverlapCannotUseAnInventedUnlistedBranch(GameTestHelper helper) {
        var recipe = recipe(helper, """
                {"inputs":[
                  {"stack":{"id":"minecraft:iron_ingot"},"amount":1},
                  {"ingredient":{"kind":"any_of","values":[
                    {"kind":"exact","stack":{"id":"minecraft:iron_ingot"}}]},
                   "amount":2,"allocation":"mixed"}]}
                """);
        var iron = key(helper, new ItemStack(Items.IRON_INGOT));
        helper.assertFalse(
                matches(helper, recipe, "", Map.of(iron, 2L)),
                "A fully enumerated exact matcher must not send its unmatched amount to a fabricated key");
        helper.assertTrue(
                matches(helper, recipe, "", Map.of(iron, 3L)),
                "The complete fixed plus matched cost is declared once");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void exactMatcherComponentsAndSingleExecutionTotalsStayExact(GameTestHelper helper) {
        var namedIron = new ItemStack(Items.IRON_INGOT);
        namedIron.set(DataComponents.CUSTOM_NAME, Component.literal("exact matcher component"));
        var registries = helper.getLevel().registryAccess();
        var encoded = ItemStack.SINGLE_ITEM_CODEC
                .encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), namedIron).getOrThrow();
        var matcher = JsonParser.parseString("{\"kind\":\"exact\",\"stack\":" + encoded + "}");
        var declaration = JsonParser.parseString("{\"inputs\":[{\"ingredient\":{},\"amount\":2}]}").getAsJsonObject();
        declaration.getAsJsonArray("inputs").get(0).getAsJsonObject().add("ingredient", matcher);
        var exact = recipe(helper, declaration.toString());
        var named = key(helper, namedIron);
        var plain = key(helper, new ItemStack(Items.IRON_INGOT));
        helper
                .assertTrue(matches(helper, exact, "", Map.of(named, 2L)), "An exact matcher accepts its captured components");
        helper.assertFalse(
                matches(helper, exact, "", Map.of(plain, 2L)),
                "An exact matcher rejects a component-different key");
        helper.assertFalse(
                matches(helper, exact, "", Map.of(named, 1L)),
                "A later delivery cannot repair an underdeclared execution");
        helper.succeed();
    }

    private static MachineRecipe recipe(GameTestHelper helper, String declaration) {
        var json = JsonParser.parseString(declaration).getAsJsonObject();
        json.addProperty("machine", "mmcece:test_recipe_resources");
        json.addProperty("duration", 5);
        if (!json.has("inputs")) {
            json.add("inputs", JsonParser.parseString("[]"));
        }
        if (!json.has("outputs")) {
            json.add("outputs", JsonParser.parseString("[{\"stack\":{\"id\":\"minecraft:diamond\"},\"amount\":1}]"));
        }

        return MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess()));
    }

    private static MachineRecipe resolve(GameTestHelper helper, MachineRecipe source, List<RecipeIngredientArrayResolution.Selection> selected) {
        var registries = helper.getLevel().registryAccess();

        return RecipeIngredientArrayResolution.resolve(source, selected, registries);
    }

    private static PatternResourceKey key(GameTestHelper helper, ItemStack stack) {
        return PatternResourceKey.capture(new NetworkHatchResource.Item(stack), helper.getLevel().registryAccess());
    }

    private static PatternRecipeDefinition pattern(GameTestHelper helper, Map<PatternResourceKey, Long> inputs, Map<PatternResourceKey, Long> outputs) {
        var definition = PatternDefinition.capture(new ItemStack(Items.PAPER), helper.getLevel().registryAccess());

        return new PatternRecipeDefinition(definition, inputs, outputs);
    }

    private static boolean matches(GameTestHelper helper, MachineRecipe recipe, String selector, Map<PatternResourceKey, Long> inputs) {
        return matches(
                helper,
                recipe,
                selector,
                pattern(helper, inputs, Map.of(key(helper, new ItemStack(Items.DIAMOND)), 1L)));
    }

    static boolean matches(GameTestHelper helper, MachineRecipe recipe, String selector, PatternRecipeDefinition pattern) {
        var proof = PatternRecipeChecks
                .prepareMatch(pattern, selector, recipe, UpgradeSnapshot.identity(0), helper.getLevel().registryAccess());
        try {
            int visits = 0;
            while (proof.status() == PatternCompatibilityProof.Status.PENDING) {
                helper.assertTrue(++visits < 10_000, "The declaration proof must finish within the focused fixture");
                proof.advance(64);
            }

            return proof.status() == PatternCompatibilityProof.Status.MATCH;
        } finally {
            proof.close();
        }
    }

    private PatternIngredientCompatibilityGameTests() {}
}
