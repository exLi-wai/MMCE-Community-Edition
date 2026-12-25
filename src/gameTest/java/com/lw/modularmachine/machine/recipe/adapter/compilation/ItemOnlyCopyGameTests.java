package com.lw.modularmachine.machine.recipe.adapter.compilation;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemPaymentData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.execution.AtomicRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class ItemOnlyCopyGameTests {

    private static final ResourceLocation TARGET = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation ID = ResourceLocation.parse("test:mixed_iron");
    private static final ResourceLocation PAYMENT = ResourceLocation.parse("mmcece_test:java_item_only_exact_payment");
    private static final RecipeAdapterCustomization TOOLTIP = new RecipeAdapterCustomization(
            List.of(),
            List.of(),
            List.of(),
            Optional.empty(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            Optional.empty(),
            Optional.empty(),
            0,
            Optional.empty(),
            Optional.empty(),
            List.of("Copied"),
            List.of(),
            List.of());

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains("mmcece_adapter")) {
            event.add(paymentRecipe());
        }
    }

    private static MachineRecipeBuilder paymentRecipe() {
        return MachineRecipeBuilder.create(PAYMENT, TARGET, 5).parallelized(false)
                .itemInputIgnoringComponents(new ItemStack(Items.IRON_INGOT), 2).setInputAllocation(ItemAllocationMode.MIXED)
                .itemInput(paymentExactItem(), 1).itemOutput(new ItemStack(Items.DIRT), 1);
    }

    private static ItemStack paymentExactItem() {
        var named = new ItemStack(Items.IRON_INGOT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("reserved exact input"));
        return named;
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void javaItemOnlyAndExactRowsShareOnePhysicalProofAndPayment(GameTestHelper helper) {
        var controller = (MachineControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, false).owner();
        var inventory = input(helper, controller).resources().inventory();
        var named = paymentExactItem();
        var source = paymentRecipe().build(helper.getLevel().registryAccess());
        var recipe = MachineRecipeCompiler.compile(source);
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        inventory.setStackInSlot(1, named);
        assertNoMatch(helper, controller, List.of(recipe));
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 2));
        assertPayments(helper, controller, List.of(recipe), Map.of(0, 2L, 1, 1L));
        // The isolated catalogs above prove allocation without granting production
        // authority. Commit through the real Java declaration's published catalog.
        var catalog = MachineRecipeService.catalogFor(controller).orElseThrow();
        helper.assertTrue(catalog.definition(PAYMENT.toString()) != null, "The Java payment fixture was published");
        var search = RecipeSearch.begin(controller, catalog, Set.of(PAYMENT.toString())).orElseThrow();
        var found = search.advance(8192);
        for (int visit = 1; visit < 64 && found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED; visit++) {
            found = search.advance(8192);
        }
        helper
                .assertValueEqual(found.status(), RecipePlanner.Status.SELECTED, "The published multirow recipe is startable");
        var plan = found.plan().orElseThrow();
        helper
                .assertValueEqual(plan.recipe().id(), PAYMENT.toString(), "The committed plan uses the registered Java recipe");
        var started = plan.start(8192);
        helper.assertValueEqual(
                started,
                AtomicRecipeStarter.Result.STARTED,
                "The published ordinary multirow proof pays once");
        helper.assertTrue(
                inventory.getStackInSlot(0).isEmpty() && inventory.getStackInSlot(1).isEmpty(),
                "Both exact and item-only rows pay their own physical slices");
        helper.assertTrue(
                controller.runningRecipe().orElseThrow().recipeId().equals(PAYMENT),
                "The committed paid run retains the registered recipe identity");
        helper.assertValueEqual(
                plan.start(8192),
                AtomicRecipeStarter.Result.ALREADY_RUNNING,
                "A consumed startup proof cannot pay twice");
        var paid = controller.runningRecipe().orElseThrow();
        helper.assertValueEqual(paid.save().getInt("schema"), 5, "The committed run uses the paid definition schema");
        helper.assertTrue(
                paid.definition().getList("inputs", Tag.TAG_COMPOUND).isEmpty(),
                "The committed run omits both served startup-item rows");
        var saved = controller.saveWithoutMetadata(helper.getLevel().registryAccess());
        controller.loadWithComponents(saved, helper.getLevel().registryAccess());
        var restored = controller.runningRecipe().orElseThrow();
        helper.assertValueEqual(restored.runId(), paid.runId(), "Controller NBT recovery retains the same paid run");
        helper.assertTrue(
                restored.definition().getList("inputs", Tag.TAG_COMPOUND).isEmpty() && inventory.getStackInSlot(0).isEmpty() && inventory.getStackInSlot(1).isEmpty(),
                "Controller NBT recovery neither recreates startup requirements nor consumes any additional input");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void directItemOnlyInputPaysWithAndWithoutDiamond(GameTestHelper helper) {
        var controller = (MachineControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, false).owner();
        var bus = input(helper, controller);
        var names = List.of("first", "second");
        for (int slot = 0; slot < names.size(); slot++) {
            var iron = new ItemStack(Items.IRON_INGOT);
            iron.set(DataComponents.CUSTOM_NAME, Component.literal(names.get(slot)));
            bus.resources().inventory().setStackInSlot(slot, iron);
        }

        var json = source();
        var optional = originalAndCopies(helper, json);
        json.getAsJsonArray("ingredient_arrays").get(0).getAsJsonObject().addProperty("optional", false);
        var required = originalAndCopies(helper, json);
        assertPayments(helper, controller, optional, Map.of(0, 1L, 1, 1L));
        assertNoMatch(helper, controller, required);

        bus.resources().inventory().setStackInSlot(2, new ItemStack(Items.DIAMOND));
        var withDiamond = Map.of(0, 1L, 1, 1L, 2, 1L);
        assertPayments(helper, controller, optional, withDiamond);
        assertPayments(helper, controller, required, withDiamond);
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void exactGroupAndItemOnlyInputSharePhysicalIron(GameTestHelper helper) {
        var controller = (MachineControllerBlockEntity) RecipeResourceRegressionGameTests.build(helper, false).owner();
        var inventory = input(helper, controller).resources().inventory();
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        var named = new ItemStack(Items.IRON_INGOT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("spare"));
        inventory.setStackInSlot(1, named);
        var json = source();
        var group = json.getAsJsonArray("ingredient_arrays").get(0).getAsJsonObject();
        group.addProperty("optional", false);
        group.getAsJsonArray("alternatives").get(0).getAsJsonObject().getAsJsonObject("item")
                .addProperty("id", "minecraft:iron_ingot");
        var recipes = originalAndCopies(helper, json);
        assertNoMatch(helper, controller, recipes);
        inventory.setStackInSlot(1, named.copyWithCount(2));
        assertPayments(helper, controller, recipes, Map.of(0, 1L, 1, 2L));
        RecipeResourceRegressionGameTests.assertMixedIronCheckerSlices(helper, controller, json);
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 2));
        for (var recipe : recipes) {
            var plan = search(helper, controller, recipe).plan().orElseThrow();
            helper.assertValueEqual(inputLimit(helper, plan, 2), 1, "Four iron ingots cannot pay two three-ingot runs");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void defaultCopyKeepsAllSixtyFiveGroups(GameTestHelper helper) {
        var json = source();
        var groups = json.getAsJsonArray("ingredient_arrays");
        var water = JsonParser.parseString("""
                {"alternatives":[{"resource":"fluid","fluid":{"id":"minecraft:water","amount":1},"amount":1}]}
                """);
        while (groups.size() < 65) {
            groups.add(water.deepCopy());
        }
        var copied = copy(helper, json, RecipeAdapterCustomization.NONE);
        helper.assertValueEqual(copied.ingredientArrays().inputs().size(), 65, "Copied group count");
        helper.assertTrue(copied.inputs().getFirst().ignoresComponents(), "Direct item-only input");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void appendedStaticInputKeepsSixtyFiveGroupsAndItsAllocation(GameTestHelper helper) {
        var json = source();
        json.getAsJsonArray("inputs").get(0).getAsJsonObject().addProperty("allocation", "single_key");
        var groups = json.getAsJsonArray("ingredient_arrays");
        var water = JsonParser.parseString("""
                {"alternatives":[{"resource":"fluid","fluid":{"id":"minecraft:water","amount":1},"amount":1}]}
                """);
        while (groups.size() < 65) {
            groups.add(water.deepCopy());
        }
        var additions = new RecipeAdapterCustomization.ResourceAdditions(
                List.of(
                        new ItemAmount(new ItemStack(Items.GOLD_INGOT), 2, 1, "", "exact", ItemStack.EMPTY, false, 0, 0, false)
                                .withAllocation(ItemAllocationMode.MIXED)),
                IngredientArrayData.NONE,
                ItemPaymentData.NONE,
                List.of(),
                Optional.empty(),
                Map.of());
        var settings = new RecipeAdapterCustomization(
                List.of(),
                List.of(),
                List.of(),
                Optional.empty(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Optional.empty(),
                Optional.empty(),
                0,
                Optional.empty(),
                Optional.empty(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                additions);
        var copied = copy(helper, json, settings);
        helper.assertValueEqual(
                copied.ingredientArrays().inputs().size(),
                65,
                "An appended static item does not invent another material group");
        helper.assertTrue(
                copied.inputs().size() == 2 && copied.inputs().getFirst().ignoresComponents(),
                "The source item-only row remains an ordinary row");
        helper.assertValueEqual(
                copied.inputs().getFirst().allocation(),
                ItemAllocationMode.SINGLE_KEY,
                "Copied source allocation");
        helper.assertValueEqual(
                copied.inputs().getLast().allocation(),
                ItemAllocationMode.MIXED,
                "Appended input allocation");
        helper.succeed();
    }

    private static JsonObject source() {
        return JsonParser
                .parseString(
                        """
                                {"type":"mmcece:machine","machine":"test:source","duration":5,
                                 "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2,"match":"item"}],
                                 "ingredient_arrays":[{"optional":true,"alternatives":[{"resource":"item","item":{"id":"minecraft:diamond"},"amount":1}]}],
                                 "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}]}
                                """)
                .getAsJsonObject();
    }

    private static int inputLimit(GameTestHelper helper, RecipeStartPlan plan, int request) {
        var progress = plan.prepareInputLimit(request, 0);
        for (int visit = 0; !progress.complete() && visit < 4096; visit++) {
            progress = plan.prepareInputLimit(request, 1);
            helper.assertTrue(progress.workUsed() <= 1, "Copied item input admission exceeded its owner budget");
        }
        helper.assertTrue(progress.complete(), "Copied item input admission did not finish its bounded slices");

        return progress.maximum();
    }

    private static MachineHatchBlockEntity input(GameTestHelper helper, MachineControllerBlockEntity controller) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(controller.structurePosition().offset(-1, 0, 1));
    }

    private static List<MachineRecipe> originalAndCopies(GameTestHelper helper, JsonObject json) {
        var nativeJson = json.deepCopy();
        nativeJson.addProperty("machine", TARGET.toString());
        var nativeRecipe = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(nativeJson, helper.getLevel().registryAccess()));
        return List.of(nativeRecipe, copy(helper, json, RecipeAdapterCustomization.NONE), copy(helper, json, TOOLTIP));
    }

    private static MachineRecipe copy(GameTestHelper helper, JsonObject json, RecipeAdapterCustomization customization) {
        var source = RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess());
        var settings = new RecipeAdapterImport("copy", source.machineId(), List.of(), true, 0, 0, 0, customization);
        return MachineRecipeCompiler.compile(
                MachineRecipeCopies.copy(source, TARGET, settings, new RecipeAdapterCustomizations(settings.customization())));
    }

    private static void assertPayments(GameTestHelper helper, MachineControllerBlockEntity controller, List<MachineRecipe> recipes, Map<Integer, Long> expected) {
        var inventory = input(helper, controller).resources().inventory();
        for (var recipe : recipes) {
            var result = search(helper, controller, recipe);
            helper.assertValueEqual(result.status(), RecipePlanner.Status.SELECTED, "Payable recipe");
            var counts = new HashMap<Integer, Long>();
            for (var deduction : result.plan().orElseThrow().deductions()) {
                int slot = deduction.slot().slot();
                var key = ItemResourceKey.of(inventory.getStackInSlot(slot), helper.getLevel().registryAccess());
                helper.assertValueEqual(deduction.key(), key, "Exact components of slot " + slot);
                counts.merge(slot, deduction.count(), Long::sum);
            }
            helper.assertValueEqual(counts, expected, "Physical deductions by inventory slot");
        }
    }

    private static void assertNoMatch(GameTestHelper helper, MachineControllerBlockEntity controller, List<MachineRecipe> recipes) {
        for (var recipe : recipes) {
            helper.assertValueEqual(
                    search(helper, controller, recipe).status(),
                    RecipePlanner.Status.NO_MATCH,
                    "Missing required item");
        }
    }

    private static RecipeSearch.Result search(GameTestHelper helper, MachineControllerBlockEntity controller, MachineRecipe recipe) {
        var candidate = RecipeItemCallbackService.compilePrepared(recipe, ID, helper.getLevel().registryAccess());
        var catalog = RecipeCatalog
                .fromDefinitions(TARGET, List.of(candidate), Map.of(ID.toString(), recipe), () -> true, null, List.of());
        var search = RecipeSearch.begin(controller, catalog).orElseThrow();
        var result = search.advance(8192);
        for (int slice = 1; slice < 64 && result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED; slice++) {
            result = search.advance(8192);
        }
        return result;
    }
}
