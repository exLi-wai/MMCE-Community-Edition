package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemPreparation;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class RecipeBuilderAllocationGameTests {

    private RecipeBuilderAllocationGameTests() {}

    @GameTest(template = "empty16")
    public static void javaMatcherInputsKeepAllOrdinaryRowsAndTheirAllocation(GameTestHelper helper) {
        var builder = MachineRecipeBuilder.create(
                ResourceLocation.parse("test:java_matcher_rows"),
                ResourceLocation.parse("mmcece:test_recipe_resources"),
                5);
        for (int row = 0; row < 257; row++) {
            builder.itemInput(new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot")), 1)
                    .setInputAllocation(row % 2 == 0 ? ItemAllocationMode.MIXED : ItemAllocationMode.SINGLE_KEY);
        }
        var source = builder.itemOutput(new ItemStack(Items.DIRT), 1).build(helper.getLevel().registryAccess());
        var recipe = MachineRecipeCompiler.compile(source);
        helper.assertValueEqual(recipe.inputs().size(), 257, "Ordinary matcher input count");
        helper.assertTrue(recipe.ingredientArrays().isEmpty(), "Ordinary matchers do not consume material-group slots");
        for (int row = 0; row < recipe.inputs().size(); row++) {
            var input = recipe.inputs().get(row);
            helper.assertTrue(input.matcher().orElseThrow() instanceof ItemInputMatcher.ItemId, "Symbolic item identity");
            helper.assertValueEqual(
                    input.allocation(),
                    row % 2 == 0 ? ItemAllocationMode.MIXED : ItemAllocationMode.SINGLE_KEY,
                    "Allocation of ordinary row " + row);
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void javaTagInputWaitsForStagedMembershipWithoutPlaceholder(GameTestHelper helper) {
        var tag = ResourceLocation.parse("test:staged_java_ingredient");
        var source = MachineRecipeBuilder
                .create(
                        ResourceLocation.parse("test:java_staged_tag"),
                        ResourceLocation.parse("mmcece:test_recipe_resources"),
                        5)
                .itemInput(new ItemInputMatcher.Tag(tag), 2, 1, "feed").setInputAllocation(ItemAllocationMode.SINGLE_KEY)
                .itemOutput(new ItemStack(Items.DIRT), 1).build(helper.getLevel().registryAccess());
        var declared = source.resources().get(RecipeResourceDefinitions.ITEM).inputs().getFirst();
        helper.assertTrue(declared.ingredientStack().isEmpty(), "An unresolved tag has no invented item prototype");
        var first = RecipeItemMatcherCompilation
                .resolve(source, new RecipeAdapterTags(Map.of(tag, List.of(Items.IRON_INGOT))));
        var second = RecipeItemMatcherCompilation
                .resolve(source, new RecipeAdapterTags(Map.of(tag, List.of(Items.GOLD_INGOT))));
        var firstRecipe = MachineRecipeCompiler.compile(first);
        var secondRecipe = MachineRecipeCompiler.compile(second);
        helper
                .assertTrue(!firstRecipe.sameDefinition(secondRecipe), "Changed staged membership changes definition identity");
        for (var input : List.of(firstRecipe.inputs().getFirst(), secondRecipe.inputs().getFirst())) {
            helper.assertValueEqual(input.allocation(), ItemAllocationMode.SINGLE_KEY, "Staging retains allocation");
            helper.assertValueEqual(input.selector(), "feed", "Staging retains the ordinary input selector");
        }
        helper.assertTrue(
                firstRecipe.inputs().getFirst().matcher().orElseThrow().matches(new ItemStack(Items.IRON_INGOT)) && !firstRecipe.inputs().getFirst().matcher().orElseThrow().matches(new ItemStack(Items.GOLD_INGOT)),
                "A later tag snapshot cannot rewrite the previous declaration");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void inputModifierUsesOnlyAnExactPrototypeAndCannotBypassMixedRejection(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var registries = helper.getLevel().registryAccess();
        var modifier = ResourceLocation.parse("typed_test:exact_matcher_input_modifier");
        var recipeId = ResourceLocation.parse("typed_test:exact_matcher_modifier_recipe");
        int[] calls = { 0 };
        RecipeItemCallbackService.registerInputModifier(modifier, (context, prototype) -> {
            calls[0]++;
            return new RecipeItemCallbacks.ItemRequirement(new ItemStack(Items.GOLD_INGOT), 3);
        });
        try {
            var declaration = JsonParser.parseString("""
                    {"machine":"mmcece:test_recipe_resources","duration":5,
                     "inputs":[{"ingredient":{"kind":"exact","stack":{"id":"minecraft:iron_ingot"}},"amount":2}],
                     "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "item_callbacks":[{"io":"input","row":0,"modifiers":["typed_test:exact_matcher_input_modifier"]}]}
                    """).getAsJsonObject();
            var context = RecipeItemPreparation.context(ticket, recipeId, Optional.empty(), 1);
            var prepared = RecipeItemCallbackService
                    .prepareInputs(RecipeTestDefinitions.compile(declaration, registries), context, registries);
            helper.assertTrue(prepared.isPresent(), "A fully exact matcher can provide the declared modifier prototype");
            var input = prepared.orElseThrow().definition().inputs().getFirst();
            helper.assertTrue(
                    input.matcher().isEmpty() && input.ingredientStack().is(Items.GOLD_INGOT) && input.amount() == 3,
                    "A prepared input has only the returned exact prototype and amount");
            var row = declaration.getAsJsonArray("inputs").get(0).getAsJsonObject();
            row.addProperty("allocation", "mixed");
            helper.assertTrue(
                    RecipeItemCallbackService
                            .prepareInputs(RecipeTestDefinitions.compile(declaration, registries), context, registries).isEmpty(),
                    "An explicit mixed prototype callback is rejected before execution");
            row.remove("allocation");
            row.add("ingredient", JsonParser.parseString("{\"kind\":\"item\",\"id\":\"minecraft:iron_ingot\"}"));
            helper.assertTrue(
                    RecipeItemCallbackService
                            .prepareInputs(RecipeTestDefinitions.compile(declaration, registries), context, registries).isEmpty(),
                    "An unselected ordinary symbolic row cannot run a prototype modifier on its display member");
            helper.assertValueEqual(calls[0], 1, "Rejected policies and unselected symbolic rows never invoke the modifier");
        } finally {
            RecipeItemCallbackService.removeInputModifier(modifier);
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void groupMatcherCodecAndSelectedRowKeepOneMatchingAuthority(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var ops = registries.createSerializationContext(JsonOps.INSTANCE);
        var choice = new IngredientArrayData.Choice(
                "item",
                Optional.of(new ItemStack(Items.DIRT)),
                Optional.empty(),
                Optional.empty(),
                2,
                1,
                Optional.empty(),
                List.of())
                .withMatcher(
                        new ItemInputMatcher.Tag(
                                ResourceLocation.parse("test:group_codec_members"),
                                List.of(
                                        ResourceLocation.parse("minecraft:iron_ingot"),
                                        ResourceLocation.parse("minecraft:gold_ingot"))))
                .withAllocation(ItemAllocationMode.MIXED);
        var encoded = IngredientArrayData.Choice.CODEC.encodeStart(ops, choice).getOrThrow().getAsJsonObject();
        helper.assertTrue(
                encoded.has("ingredient") && !encoded.has("item") && !encoded.has("match"),
                "A matcher choice exports one authoritative predicate");
        helper.assertValueEqual(
                IngredientArrayData.Choice.CODEC.parse(ops, encoded).getOrThrow(),
                choice,
                "The choice codec preserves matcher membership and allocation");
        for (String legacy : List.of("item", "match")) {
            var invalid = encoded.deepCopy();
            if (legacy.equals("item")) {
                invalid.add("item", JsonParser.parseString("{\"id\":\"minecraft:dirt\"}"));
            } else {
                invalid.addProperty("match", "exact");
            }
            boolean rejected = false;
            try {
                IngredientArrayData.Choice.CODEC.parse(ops, invalid).getOrThrow();
            } catch (RuntimeException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "A source choice cannot combine ingredient with " + legacy);
        }
        var source = MachineRecipeBuilder
                .create(
                        ResourceLocation.parse("test:group_codec_resolve"),
                        ResourceLocation.parse("mmcece:test_recipe_resources"),
                        5)
                .ingredientArrayInput(new IngredientArrayData.Group(List.of(choice), 1, false, ""))
                .itemOutput(new ItemStack(Items.DIRT), 1).build(registries);
        var resolved = RecipeIngredientArrayResolution.resolve(
                MachineRecipeCompiler.compile(source),
                List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.empty())),
                registries);
        helper
                .assertTrue(resolved.inputs().getFirst().matcher().isPresent(), "A selected mixed group preserves its matcher");
        helper.succeed();
    }
}
