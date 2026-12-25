package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Single-key combinations retain row identity and one shared physical balance.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class SingleKeyCandidateGameTests {

    private static final ResourceLocation PAIR = ResourceLocation.parse("mmcece_test:single_key_candidates_pair");
    private static final ResourceLocation THREE = ResourceLocation.parse("mmcece_test:single_key_candidates_three");
    private static final ResourceLocation MISSING = ResourceLocation.parse("mmcece_test:single_key_candidates_missing");
    private static final ResourceLocation RESERVED = ResourceLocation.parse("mmcece_test:single_key_candidates_reserved");
    private static final ResourceLocation CHECKER = ResourceLocation.parse("mmcece_test:single_key_candidates_checker");
    private static final int MAX_WORK = 65_536;

    private SingleKeyCandidateGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains("mmcece_adapter")) {
            for (var id : List.of(PAIR, THREE, MISSING, RESERVED)) {
                event.add(id, RecipeTestDefinitions.decode(declaration(id, event.registries()), event.registries()));
            }
        }
    }

    @GameTest(template = "empty16", batch = "single_key_candidates", timeoutTicks = 100)
    public static void repeatedRowsAdvanceTheLastKeyAndPayEachPhysicalSlotOnce(GameTestHelper helper) {
        var fixture = fixture(helper, false, false);
        var recipe = fixture.catalog().definition(PAIR.toString());
        var small = allocation(helper, fixture, recipe, 1).orElseThrow();
        var large = allocation(helper, fixture, recipe, 128).orElseThrow();
        helper.assertValueEqual(
                small.deductions(new long[] { 2, 2 }),
                large.deductions(new long[] { 2, 2 }),
                "Candidate enumeration retains the same witness across budget slices");
        assertDeductions(helper, fixture, small.deductions(new long[] { 2, 0 }), Map.of(0, 1L, 1, 1L));
        assertDeductions(helper, fixture, small.deductions(new long[] { 0, 2 }), Map.of(2, 1L, 3, 1L));
        assertUnpaid(helper, fixture);

        var controller = (MachineControllerBlockEntity) fixture.ticket().owner();
        var found = search(helper, fixture, PAIR, 1);
        helper.assertValueEqual(
                found.status(),
                RecipePlanner.Status.SELECTED,
                "Published single-key pair remains searchable");
        var plan = found.plan().orElseThrow();
        assertDeductions(helper, fixture, plan.deductions(), Map.of(0, 1L, 1, 1L, 2, 1L, 3, 1L));
        assertUnpaid(helper, fixture);
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, 0),
                AtomicRecipeStarter.Result.BUSY,
                "No owner work cannot commit the chosen key combination");
        var result = AtomicRecipeStarter.Result.BUSY;
        for (int visits = 0; result == AtomicRecipeStarter.Result.BUSY && visits < MAX_WORK / 32; visits++) {
            result = AtomicRecipeStarter.start(plan, 32);
        }
        helper
                .assertValueEqual(result, AtomicRecipeStarter.Result.STARTED, "One key per row reaches the unique transaction");
        assertPaid(helper, fixture);
        helper.assertTrue(
                controller.runningRecipe().orElseThrow().recipeId().equals(PAIR),
                "Selected pair installs its paid run");
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, 32),
                AtomicRecipeStarter.Result.ALREADY_RUNNING,
                "Repeating the chosen combination cannot deduct it twice");
        assertPaid(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "single_key_candidates", timeoutTicks = 100)
    public static void oneRowCannotMixTwoInsufficientComponentKeys(GameTestHelper helper) {
        var fixture = fixture(helper, false, false);
        var recipe = fixture.catalog().definition(THREE.toString());
        helper.assertTrue(
                allocation(helper, fixture, recipe, 1).isEmpty(),
                "A2 plus B2 cannot satisfy a single-key row demanding three");
        helper.assertValueEqual(
                search(helper, fixture, THREE, 1).status(),
                RecipePlanner.Status.NO_MATCH,
                "Each complete insufficient exact key rejects the row without mixed fallback");
        assertUnpaid(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "single_key_candidates", timeoutTicks = 100)
    public static void missingSelectorCannotBorrowTheSharedCandidateTable(GameTestHelper helper) {
        var fixture = fixture(helper, false, false);
        var recipe = fixture.catalog().definition(MISSING.toString());
        helper.assertTrue(
                allocation(helper, fixture, recipe, 1).isEmpty(),
                "Enough exact items in another selector do not create a row candidate");
        helper.assertValueEqual(
                search(helper, fixture, MISSING, 1).status(),
                RecipePlanner.Status.NO_MATCH,
                "The selector remains part of the authoritative physical matching");
        assertUnpaid(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "single_key_candidates", timeoutTicks = 100)
    public static void anExactReservationCanForceTheEarlierSingleKeyRowToItsNextKey(GameTestHelper helper) {
        var fixture = fixture(helper, false, false);
        var recipe = fixture.catalog().definition(RESERVED.toString());
        var selected = allocation(helper, fixture, recipe, 1).orElseThrow();
        assertDeductions(helper, fixture, selected.deductions(new long[] { 2, 0 }), Map.of(2, 1L, 3, 1L));
        assertDeductions(helper, fixture, selected.deductions(new long[] { 0, 2 }), Map.of(0, 1L, 1, 1L));
        assertUnpaid(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "single_key_candidates", timeoutTicks = 100)
    public static void factoryInputAdmissionRetriesKeysAndKeepsShortageReadOnly(GameTestHelper helper) {
        var fixture = fixture(helper, true, false);
        helper.assertValueEqual(
                inputLimit(helper, fixture, 3),
                1,
                "Independent factory admission cannot reuse the exact row's key capacity");
        assertUnpaid(helper, fixture);
        fixture.input().resources().inventory().setStackInSlot(3, ItemStack.EMPTY);
        var shortage = new Fixture(
                RecipeExecutionTicket.capture(fixture.ticket().owner()).orElseThrow(),
                fixture.input(),
                fixture.catalog(),
                true);
        helper.assertValueEqual(
                inputLimit(helper, shortage, 1),
                0,
                "The next exact key must individually cover its whole single-key row");
        assertUnpaid(helper, shortage);
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "single_key_candidates", timeoutTicks = 100)
    public static void declaredCheckerRowsObserveOnlyTheirSelectedExactComponentKeys(GameTestHelper helper) {
        var seen = new ArrayList<String>();
        RecipeItemCallbacks.registerChecker(CHECKER, (context, stack) -> {
            seen.add(stack.getHoverName().getString());
            return true;
        });
        try {
            var fixture = fixture(helper, false, false);
            var source = declaration(PAIR, helper.getLevel().registryAccess());
            var callbacks = new JsonArray();
            for (int row = 0; row < 2; row++) {
                var binding = new JsonObject();
                binding.addProperty("io", "input");
                binding.addProperty("row", row);
                binding.addProperty("checker", CHECKER.toString());
                callbacks.add(binding);
            }
            source.add("item_callbacks", callbacks);
            var recipe = MachineRecipeCompiler
                    .compile(RecipeTestDefinitions.decode(source, helper.getLevel().registryAccess()));
            var selected = allocation(helper, fixture, recipe, 1).orElseThrow();
            var slices = new ArrayList<RecipeItemCallbackService.InputItem>();
            selected.appendCheckerSlices(slices);
            helper.assertValueEqual(
                    slices.stream().map(RecipeItemCallbackService.InputItem::row).toList(),
                    List.of(0, 0, 1, 1),
                    "Checker slices retain logical row identity across two physical slots per key");
            helper.assertValueEqual(
                    RecipeItemCallbackService.checkInputs(
                            recipe.scriptOptions(),
                            RecipeItemPreparation.context(fixture.ticket(), PAIR, Optional.empty(), 1),
                            slices,
                            helper.getLevel().registryAccess(),
                            RecipeItemCallbackService.epoch()),
                    RecipeItemCallbackService.InputCheck.ALLOWED,
                    "Selected single-key slices pass the real read-only checker path");
            helper.assertValueEqual(
                    seen,
                    List.of("single key A", "single key A", "single key B", "single key B"),
                    "Each row sees its selected exact components in the original physical order");
            assertUnpaid(helper, fixture);
        } finally {
            RecipeItemCallbackService.removeChecker(CHECKER);
        }
        helper.succeed();
    }

    private record Fixture(
                           RecipeExecutionTicket ticket,
                           MachineHatchBlockEntity input,
                           RecipeCatalog catalog,
                           boolean shortage) {}

    private static JsonObject declaration(ResourceLocation id, HolderLookup.Provider registries) {
        var source = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,
                 "inputs":[{"amount":2,"selector":"",
                   "ingredient":{"kind":"item","id":"minecraft:iron_ingot"},"allocation":"single_key"}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var inputs = source.getAsJsonArray("inputs");
        if (id.equals(PAIR)) {
            inputs.add(inputs.get(0).deepCopy());
        } else if (id.equals(THREE)) {
            inputs.get(0).getAsJsonObject().addProperty("amount", 3);
        } else if (id.equals(MISSING)) {
            inputs.get(0).getAsJsonObject().addProperty("selector", "missing");
        } else if (id.equals(RESERVED)) {
            var exact = ItemStack.SINGLE_ITEM_CODEC
                    .encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), namedIron("A", 1)).getOrThrow();
            var row = new JsonObject();
            row.add("stack", exact.deepCopy());
            row.addProperty("amount", 2);
            row.addProperty("selector", "");
            inputs.add(row);
        }

        return source;
    }

    private static Fixture fixture(GameTestHelper helper, boolean factory, boolean shortage) {
        var owner = RecipeResourceRegressionGameTests.build(helper, factory).owner();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
        var saved = new ItemStackHandler(Math.max(5, input.resources().inventory().getSlots()));
        saved.setStackInSlot(0, namedIron("A", 1));
        saved.setStackInSlot(1, namedIron("A", 1));
        saved.setStackInSlot(2, namedIron("B", 1));
        if (!shortage) {
            saved.setStackInSlot(3, namedIron("B", 1));
        }
        saved.setStackInSlot(4, new ItemStack(Items.GOLD_INGOT, 4));
        var registries = helper.getLevel().registryAccess();
        var tag = input.saveWithFullMetadata(registries);
        tag.getCompound("mmcece").put("items", saved.serializeNBT(registries));
        input.loadWithComponents(tag, registries);

        return new Fixture(
                RecipeExecutionTicket.capture(owner).orElseThrow(),
                input,
                MachineRecipeService.catalogFor(owner).orElseThrow(),
                shortage);
    }

    private static ItemStack namedIron(String name, int count) {
        var stack = new ItemStack(Items.IRON_INGOT, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("single key " + name));

        return stack;
    }

    private static Optional<RecipeItemInputAllocation> allocation(GameTestHelper helper, Fixture fixture, MachineRecipe recipe, int budget) {
        var cursor = RecipeItemInputAllocation.begin(recipe, fixture.ticket(), 1, true);
        helper.assertValueEqual(cursor.advance(0), 0, "Zero work cannot select a single-key combination");
        helper.assertTrue(!cursor.complete(), "Zero work leaves candidates pending");
        int work = 0;
        while (!cursor.complete() && work < MAX_WORK) {
            int used = cursor.advance(budget);
            helper.assertTrue(used > 0 && used <= budget, "Candidate enumeration respects the remaining owner slice");
            work += used;
        }
        helper.assertTrue(
                cursor.complete() && work <= MAX_WORK,
                "Candidate combinations finish within the unchanged work ceiling");

        return cursor.allocation();
    }

    private static RecipeSearch.Result search(GameTestHelper helper, Fixture fixture, ResourceLocation id, int budget) {
        var search = RecipeSearch
                .begin((MachineControllerBlockEntity) fixture.ticket().owner(), fixture.catalog(), Set.of(id.toString()))
                .orElseThrow();
        var result = search.advance(0);
        helper.assertTrue(
                result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.workUsed() == 0,
                "Zero search work leaves the selected recipe pending");
        int work = 0;
        while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && work < MAX_WORK) {
            result = search.advance(budget);
            helper.assertTrue(
                    result.workUsed() > 0 && result.workUsed() <= budget,
                    "Locked search shares its remaining owner work");
            work += result.workUsed();
        }
        helper.assertTrue(
                result.status() != RecipePlanner.Status.BUDGET_EXHAUSTED && work <= MAX_WORK,
                "Locked single-key search reaches a conclusive result");

        return result;
    }

    private static int inputLimit(GameTestHelper helper, Fixture fixture, int maximum) {
        var candidate = fixture.catalog().recipes().candidate(RESERVED.toString()).orElseThrow();
        var plan = RecipeStartPlan.prepared(fixture.ticket(), fixture.catalog(), candidate, List.of(), List.of(), 42, null);
        var result = plan.prepareInputLimit(maximum, 0);
        helper.assertTrue(
                !result.complete() && result.maximum() == 0 && result.workUsed() == 0,
                "Zero input-admission work cannot publish a chosen key");
        int work = 0;
        while (!result.complete() && work < MAX_WORK) {
            helper.assertValueEqual(result.maximum(), 0, "Pending key combinations expose no partial maximum");
            result = plan.prepareInputLimit(maximum, 1);
            helper.assertTrue(
                    result.workUsed() > 0 && result.workUsed() <= 1,
                    "Factory input admission respects one owner work");
            work += result.workUsed();
        }
        helper.assertTrue(
                result.complete() && work <= MAX_WORK,
                "Factory key combinations finish within the unchanged work ceiling");

        return result.maximum();
    }

    private static void assertDeductions(GameTestHelper helper, Fixture fixture, List<RecipeStartPlan.Deduction> deductions, Map<Integer, Long> expected) {
        var actual = new HashMap<Integer, Long>();
        for (var deduction : deductions) {
            int slot = deduction.slot().slot();
            helper.assertTrue(
                    slot >= 0 && slot < 4 && !deduction.key().logicalMatcher() && !deduction.key().ignoresComponents() && deduction.key().selector().isEmpty() && deduction.key().matches(fixture.input().resources().inventory().getStackInSlot(slot)),
                    "A chosen key expands to its actual physical address and exact components");
            actual.merge(slot, deduction.count(), Math::addExact);
        }
        helper.assertValueEqual(actual, expected, "Chosen rows consume only their reserved physical slices");
    }

    private static void assertUnpaid(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < 4; slot++) {
            var stack = fixture.input().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    fixture.shortage() && slot == 3 ? stack.isEmpty() : stack.getCount() == 1 && ItemStack.isSameItemSameComponents(stack, namedIron(slot < 2 ? "A" : "B", 1)),
                    "Read-only candidate enumeration preserves every physical exact stack");
        }
        assertUnrelated(helper, fixture);
        if (fixture.ticket().owner() instanceof MachineControllerBlockEntity ordinary) {
            helper.assertTrue(ordinary.runningRecipe().isEmpty(), "Candidate enumeration installs no ordinary run");
        } else {
            helper.assertTrue(
                    ((FactoryControllerBlockEntity) fixture.ticket().owner()).runState().view().isEmpty(),
                    "Input admission installs no factory run");
        }
    }

    private static void assertPaid(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < 4; slot++) {
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(slot).isEmpty(),
                    "Each selected physical slot pays once");
        }
        assertUnrelated(helper, fixture);
    }

    private static void assertUnrelated(GameTestHelper helper, Fixture fixture) {
        var stack = fixture.input().resources().inventory().getStackInSlot(4);
        helper
                .assertTrue(stack.is(Items.GOLD_INGOT) && stack.getCount() == 4, "Ineligible candidate stock stays untouched");
    }
}
