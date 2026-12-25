package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemStackHandler;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Forced source groups cascade through overlapping rows without losing exact
 * addresses.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class ItemCapacityEliminationGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:item_capacity_elimination");
    private static final int MAX_WORK = 65_536;

    private ItemCapacityEliminationGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains("mmcece_adapter")) {
            event.add(RECIPE, RecipeTestDefinitions.decode(declaration(event.registries()), event.registries()));
        }
    }

    @GameTest(template = "empty16", batch = "item_capacity_elimination", timeoutTicks = 100)
    public static void ordinarySourceCascadeExpandsAndPaysEachExactSlotOnlyOnce(GameTestHelper helper) {
        var fixture = fixture(helper, false, false);
        var definition = fixture.catalog().definition(RECIPE.toString());
        var cursor = RecipeItemInputAllocation.begin(definition, fixture.ticket(), 1, true);
        helper.assertValueEqual(cursor.advance(0), 0, "Zero work cannot publish the forced-source witness");
        finishCursor(helper, cursor);
        var original = cursor.allocation().orElseThrow();
        var oldDebits = original.deductions(new long[] { 2, 2, 2 });
        assertCompleteDebits(helper, fixture, oldDebits);
        cursor.retarget(2);
        finishCursor(helper, cursor);
        helper.assertTrue(cursor.allocation().isEmpty(), "Two instances cannot reuse the forced physical groups");
        cursor.retarget(1);
        finishCursor(helper, cursor);
        assertCompleteDebits(helper, fixture, cursor.allocation().orElseThrow().deductions(new long[] { 2, 2, 2 }));
        helper.assertValueEqual(
                original.deductions(new long[] { 2, 2, 2 }),
                oldDebits,
                "Warm probes cannot rewrite the earlier forced-source witness");
        assertUnpaid(helper, fixture);

        var ordinary = (MachineControllerBlockEntity) fixture.ticket().owner();
        var search = RecipeSearch.begin(ordinary, fixture.catalog(), Set.of(RECIPE.toString())).orElseThrow();
        var found = search.advance(0);
        helper.assertTrue(
                found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && found.plan().isEmpty() && found.workUsed() == 0,
                "Exhausted search budget does not authorize deductions");
        int work = 0;
        while (found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && work < MAX_WORK) {
            found = search.advance(1);
            helper.assertTrue(found.workUsed() > 0 && found.workUsed() <= 1, "Search respects its remaining one-work slice");
            work += found.workUsed();
        }
        helper
                .assertValueEqual(found.status(), RecipePlanner.Status.SELECTED, "Published cascade recipe remains searchable");
        var plan = found.plan().orElseThrow();
        helper
                .assertValueEqual(plan.recipe().id(), RECIPE.toString(), "Search retains the locked published recipe identity");
        assertCompleteDebits(helper, fixture, plan.deductions());
        assertUnpaid(helper, fixture);
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, 0),
                AtomicRecipeStarter.Result.BUSY,
                "Zero start work cannot commit the forced witness");
        var result = AtomicRecipeStarter.Result.BUSY;
        for (int visits = 0; result == AtomicRecipeStarter.Result.BUSY && visits < MAX_WORK / 32; visits++) {
            result = AtomicRecipeStarter.start(plan, 32);
        }
        helper.assertValueEqual(
                result,
                AtomicRecipeStarter.Result.STARTED,
                "Forced exact slices reach the unique atomic payment");
        assertPaid(helper, fixture);
        helper.assertTrue(
                ordinary.runningRecipe().orElseThrow().recipeId().equals(RECIPE),
                "Atomic payment installs its paid run");
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, 32),
                AtomicRecipeStarter.Result.ALREADY_RUNNING,
                "A repeated start cannot deduct the forced witness twice");
        assertPaid(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "item_capacity_elimination", timeoutTicks = 100)
    public static void factoryAdmissionUsesTheSameForcedPhysicalSourceChain(GameTestHelper helper) {
        var fixture = fixture(helper, true, false);
        helper.assertValueEqual(
                inputLimit(helper, fixture, 3),
                1,
                "Factory admission counts each forced physical source once");
        assertUnpaid(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "item_capacity_elimination", timeoutTicks = 100)
    public static void ordinaryCascadeShortageDoesNotPublishItsPartialReservations(GameTestHelper helper) {
        assertShortage(helper, false);
    }

    @GameTest(template = "empty16", batch = "item_capacity_elimination", timeoutTicks = 100)
    public static void factoryCascadeShortageDoesNotPublishItsPartialReservations(GameTestHelper helper) {
        assertShortage(helper, true);
    }

    private record Fixture(
                           RecipeExecutionTicket ticket,
                           MachineHatchBlockEntity input,
                           RecipeCatalog catalog,
                           boolean shortage) {}

    private static JsonObject declaration(HolderLookup.Provider registries) {
        var result = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var inputs = new JsonArray();
        inputs.add(row(registries, "A", "B"));
        inputs.add(row(registries, "B", "C"));
        inputs.add(row(registries, "A"));
        result.add("inputs", inputs);

        return result;
    }

    private static JsonObject row(HolderLookup.Provider registries, String... members) {
        var result = JsonParser.parseString("""
                {"amount":2,"selector":"","allocation":"mixed"}
                """).getAsJsonObject();
        var alternatives = new JsonArray();
        for (var member : members) {
            var exact = new JsonObject();
            exact.addProperty("kind", "exact");
            exact.add(
                    "stack",
                    ItemStack.SINGLE_ITEM_CODEC
                            .encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), namedIron(member, 1)).getOrThrow());
            alternatives.add(exact);
        }
        if (members.length == 1) {
            result.add("ingredient", alternatives.get(0));
        } else {
            var anyOf = new JsonObject();
            anyOf.addProperty("kind", "any_of");
            anyOf.add("values", alternatives);
            result.add("ingredient", anyOf);
        }

        return result;
    }

    private static Fixture fixture(GameTestHelper helper, boolean factory, boolean shortage) {
        var owner = RecipeResourceRegressionGameTests.build(helper, factory).owner();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
        int slotCount = Math.max(7, input.resources().inventory().getSlots());
        var saved = new ItemStackHandler(slotCount);
        for (int slot = 0; slot < 6; slot++) {
            if (!shortage || slot != 5) {
                saved.setStackInSlot(slot, namedIron(String.valueOf((char) ('A' + slot / 2)), 1));
            }
        }
        saved.setStackInSlot(6, namedIron("unrelated", 4));
        var registries = helper.getLevel().registryAccess();
        var tag = input.saveWithFullMetadata(registries);
        tag.getCompound("mmcece").put("items", saved.serializeNBT(registries));
        input.loadWithComponents(tag, registries);
        helper.assertValueEqual(
                input.resources().inventory().getSlots(),
                slotCount,
                "Occupied tail slots preserve all exact physical sources");

        return new Fixture(
                RecipeExecutionTicket.capture(owner).orElseThrow(),
                input,
                MachineRecipeService.catalogFor(owner).orElseThrow(),
                shortage);
    }

    private static ItemStack namedIron(String name, int count) {
        var stack = new ItemStack(Items.IRON_INGOT, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("elimination " + name));

        return stack;
    }

    private static void finishCursor(GameTestHelper helper, RecipeItemInputAllocation.Cursor cursor) {
        int work = 0;
        while (!cursor.complete() && work < MAX_WORK) {
            int used = cursor.advance(1);
            helper.assertTrue(used > 0 && used <= 1, "Forced-source proof respects the remaining one-work slice");
            work += used;
        }
        helper.assertTrue(cursor.complete(), "Forced-source proof completes within its explicit work ceiling");
    }

    private static int inputLimit(GameTestHelper helper, Fixture fixture, int limit) {
        var candidate = fixture.catalog().recipes().candidate(RECIPE.toString()).orElseThrow();
        var plan = RecipeStartPlan.prepared(fixture.ticket(), fixture.catalog(), candidate, List.of(), List.of(), 42, null);
        var result = plan.prepareInputLimit(limit, 0);
        helper.assertTrue(
                !result.complete() && result.maximum() == 0 && result.workUsed() == 0,
                "No owner work cannot publish the forced-source capacity");
        int work = 0;
        while (!result.complete() && work < MAX_WORK) {
            helper.assertValueEqual(result.maximum(), 0, "Pending forced-source admission exposes no partial maximum");
            result = plan.prepareInputLimit(limit, 1);
            helper.assertTrue(result.workUsed() > 0 && result.workUsed() <= 1, "Admission shares the owner's remaining work");
            work += result.workUsed();
        }
        helper.assertTrue(result.complete(), "Forced-source admission completes within its explicit work ceiling");

        return result.maximum();
    }

    private static void assertShortage(GameTestHelper helper, boolean factory) {
        var fixture = fixture(helper, factory, true);
        helper.assertValueEqual(
                inputLimit(helper, fixture, 1),
                0,
                "The cascading final row cannot obtain its missing second C item");
        assertUnpaid(helper, fixture);
        helper.succeed();
    }

    private static void assertCompleteDebits(GameTestHelper helper, Fixture fixture, List<RecipeStartPlan.Deduction> deductions) {
        var actual = new HashMap<Integer, Long>();
        for (var deduction : deductions) {
            int slot = deduction.slot().slot();
            helper.assertTrue(
                    slot >= 0 && slot < 6 && deduction.count() == 1 && !deduction.key().logicalMatcher() && !deduction.key().ignoresComponents() && deduction.key().selector().isEmpty() && deduction.key().matches(fixture.input().resources().inventory().getStackInSlot(slot)),
                    "Forced group expansion retains the real selector, components and physical slot");
            actual.merge(slot, deduction.count(), Math::addExact);
        }
        helper.assertValueEqual(
                actual,
                Map.of(0, 1L, 1, 1L, 2, 1L, 3, 1L, 4, 1L, 5, 1L),
                "Every compressed pair expands to its two real exact item slots");
    }

    private static void assertUnpaid(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < 6; slot++) {
            var actual = fixture.input().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    fixture.shortage() && slot == 5 ? actual.isEmpty() : actual.getCount() == 1 && ItemStack.isSameItemSameComponents(actual, namedIron(String.valueOf((char) ('A' + slot / 2)), 1)),
                    "Read-only cascading proof preserves each exact source item");
        }
        assertUnrelated(helper, fixture);
        if (fixture.ticket().owner() instanceof MachineControllerBlockEntity ordinary) {
            helper.assertTrue(ordinary.runningRecipe().isEmpty(), "Input proof installs no ordinary run");
        } else {
            helper.assertTrue(
                    ((FactoryControllerBlockEntity) fixture.ticket().owner()).runState().view().isEmpty(),
                    "Input proof installs no factory run");
        }
    }

    private static void assertPaid(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < 6; slot++) {
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(slot).isEmpty(),
                    "Atomic payment deducts every exact source once");
        }
        assertUnrelated(helper, fixture);
    }

    private static void assertUnrelated(GameTestHelper helper, Fixture fixture) {
        var spare = fixture.input().resources().inventory().getStackInSlot(6);
        helper.assertTrue(
                spare.getCount() == 4 && ItemStack.isSameItemSameComponents(spare, namedIron("unrelated", 1)),
                "An ineligible exact component variant cannot enter the forced-source payment");
    }
}
