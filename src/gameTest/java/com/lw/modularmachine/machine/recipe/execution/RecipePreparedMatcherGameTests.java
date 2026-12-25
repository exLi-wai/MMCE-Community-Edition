package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchInvalidation;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Prepared matcher branches prove physical rows even without static count
 * aliases.
 */
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class RecipePreparedMatcherGameTests {

    private static final ResourceLocation ID = ResourceLocation.parse("typed_test:prepared_matcher");

    private RecipePreparedMatcherGameTests() {}

    @GameTest(template = "empty16")
    public static void optionalUnionUsesAvailableComponentsAndOmitsOnlyAnUnpayableGroup(GameTestHelper helper) {
        var controller = (MachineControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, false).owner();
        var inventory = input(helper, controller).resources().inventory();
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        var gold = new ItemStack(Items.GOLD_INGOT, 2);
        gold.set(DataComponents.CUSTOM_NAME, Component.literal("actual gold"));
        inventory.setStackInSlot(1, gold);
        var declaration = source();
        declaration.getAsJsonArray("ingredient_arrays").get(0).getAsJsonObject().addProperty("optional", true);
        var selected = search(helper, controller, declaration, 1).plan().orElseThrow();
        helper.assertValueEqual(selected.recipe().inputs().size(), 2, "Available optional matcher was selected");
        assertDeductions(helper, selected, Map.of(0, 1L, 1, 2L));
        assertDeductions(helper, search(helper, controller, declaration, 8192).plan().orElseThrow(), Map.of(0, 1L, 1, 2L));
        helper.assertValueEqual(inventory.getStackInSlot(1).getCount(), 2, "Preparation leaves actual gold unchanged");

        inventory.setStackInSlot(1, gold.copyWithCount(1));
        var omitted = search(helper, controller, declaration, 1).plan().orElseThrow();
        helper.assertValueEqual(omitted.recipe().inputs().size(), 1, "Unpayable optional group can be omitted");
        assertDeductions(helper, omitted, Map.of(0, 1L));
        helper.assertValueEqual(inventory.getStackInSlot(1).getCount(), 1, "Omitted group does not consume gold");
        helper.assertTrue(controller.runningRecipe().isEmpty(), "Preparation installs no run");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void zeroChanceUnionStillRequiresJointCapacityAndItsExactSelector(GameTestHelper helper) {
        var controller = (MachineControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, false).owner();
        var inventory = input(helper, controller).resources().inventory();
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        inventory.setStackInSlot(1, new ItemStack(Items.GOLD_INGOT));
        var declaration = source();
        var group = declaration.getAsJsonArray("ingredient_arrays").get(0).getAsJsonObject();
        group.addProperty("chance", 0);
        helper.assertValueEqual(
                search(helper, controller, declaration, 1).status(),
                RecipePlanner.Status.NO_MATCH,
                "Native and zero-chance rows cannot count the same iron twice");
        inventory.setStackInSlot(1, new ItemStack(Items.GOLD_INGOT, 2));
        var selected = search(helper, controller, declaration, 1).plan().orElseThrow();
        helper.assertValueEqual(selected.recipe().inputs().size(), 2, "Required zero-chance matcher stays in the plan");
        assertDeductions(helper, selected, Map.of(0, 1L));
        group.addProperty("selector", "other");
        helper.assertValueEqual(
                search(helper, controller, declaration, 1).status(),
                RecipePlanner.Status.NO_MATCH,
                "An uncaptured matcher alias does not bypass physical selector matching");
        helper.assertValueEqual(
                inventory.getStackInSlot(0).getCount(),
                1,
                "Capacity rejection leaves native input unchanged");
        helper.assertValueEqual(inventory.getStackInSlot(1).getCount(), 2, "Zero-chance input remains unconsumed");
        helper.assertTrue(controller.runningRecipe().isEmpty(), "Capacity proof installs no run");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void unpublishedModifierSourceInvalidatesTheBranchInsteadOfReportingNoMatch(GameTestHelper helper) {
        var controller = (MachineControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, false).owner();
        var inventory = input(helper, controller).resources().inventory();
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        inventory.setStackInSlot(1, new ItemStack(Items.GOLD_INGOT, 2));
        var declaration = source();
        var group = declaration.getAsJsonArray("ingredient_arrays").get(0).getAsJsonObject();
        group.addProperty("optional", true);
        group.add("recipe_modifiers", JsonParser.parseString("""
                [{"target":"duration","io":"input","operation":"multiply","value":2}]
                """));
        // The synthetic catalog is deliberately not the service's published root.
        // Resolving conditional rules therefore loses its source proof inside BRANCH.
        RecipeSearchInvalidation invalidation = null;
        try {
            search(helper, controller, declaration, 1);
        } catch (RecipeSearchInvalidation expected) {
            invalidation = expected;
        }
        helper.assertTrue(invalidation != null, "A missing source proof must not become NO_MATCH");
        helper.assertValueEqual(
                invalidation.stage(),
                RecipeSearchInvalidation.Stage.BRANCH_PREPARATION,
                "Conditional source proof invalidates its branch");
        helper.assertValueEqual(inventory.getStackInSlot(0).getCount(), 1, "Lost source proof leaves iron unchanged");
        helper.assertValueEqual(inventory.getStackInSlot(1).getCount(), 2, "Lost source proof leaves gold unchanged");
        helper.assertTrue(controller.runningRecipe().isEmpty(), "Lost source proof installs no run");
        helper.succeed();
    }

    private static JsonObject source() {
        return JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,
                 "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":1}],
                 "ingredient_arrays":[{"alternatives":[{"resource":"item","amount":2,
                   "ingredient":{"kind":"any_of","values":[
                     {"kind":"item","id":"minecraft:iron_ingot"},
                     {"kind":"item","id":"minecraft:gold_ingot"}]}}]}],
                 "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}]}
                """).getAsJsonObject();
    }

    private static RecipeSearch.Result search(GameTestHelper helper, MachineControllerBlockEntity controller, JsonObject declaration, int budget) {
        var registries = helper.getLevel().registryAccess();
        var definition = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(declaration, registries));
        var candidate = definition.compile(ID, registries);
        var catalog = RecipeCatalog.fromDefinitions(
                controller.structureMachineId(),
                List.of(candidate),
                Map.of(ID.toString(), definition),
                () -> true,
                null,
                List.of());
        var search = RecipeSearch.begin(controller, catalog).orElseThrow();
        var result = search.advance(0);
        helper.assertValueEqual(result.workUsed(), 0, "Empty search budget");
        for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 32768; visit++) {
            result = search.advance(budget);
            helper.assertTrue(result.workUsed() <= budget, "Prepared matcher respects remaining work");
        }
        helper.assertTrue(result.status() != RecipePlanner.Status.BUDGET_EXHAUSTED, "Prepared matcher search completes");

        return result;
    }

    private static MachineHatchBlockEntity input(GameTestHelper helper, MachineControllerBlockEntity controller) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(controller.structurePosition().offset(-1, 0, 1));
    }

    private static void assertDeductions(GameTestHelper helper, RecipeStartPlan plan, Map<Integer, Long> expected) {
        var actual = new HashMap<Integer, Long>();
        for (var deduction : plan.deductions()) {
            helper.assertTrue(!deduction.key().logicalMatcher(), "Only physical component keys authorize deductions");
            actual.merge(deduction.slot().slot(), deduction.count(), Math::addExact);
        }
        helper.assertValueEqual(actual, expected, "Complete physical deductions");
    }
}
