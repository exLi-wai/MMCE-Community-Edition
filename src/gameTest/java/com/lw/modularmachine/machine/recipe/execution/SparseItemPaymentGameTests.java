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
import com.google.gson.JsonParser;

import java.util.List;
import java.util.Set;

/**
 * Real exact-address payments after the default dense-adjacency limit is
 * crossed.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class SparseItemPaymentGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:sparse_item_payment");
    private static final int ROWS = 182;
    private static final int SLOTS = 182;
    private static final int SLICE = 512;
    private static final int MAX_WORK = 8_388_608;

    private SparseItemPaymentGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains("mmcece_adapter")) {
            return;
        }
        var source = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var inputs = new JsonArray();
        for (int row = 0; row < ROWS; row++) {
            inputs.add(JsonParser.parseString("""
                    {"amount":1,
                     "ingredient":{"kind":"item","id":"minecraft:iron_ingot"},"allocation":"mixed"}
                    """));
        }
        source.add("inputs", inputs);
        event.add(RECIPE, RecipeTestDefinitions.decode(source, event.registries()));
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void denseMixedSearchPaysEachExactPhysicalSlotOnce(GameTestHelper helper) {
        var fixture = fixture(helper, false, false);
        var controller = (MachineControllerBlockEntity) fixture.ticket().owner();
        var search = RecipeSearch.begin(controller, fixture.catalog(), Set.of(RECIPE.toString())).orElseThrow();
        var found = search.advance(0);
        helper.assertTrue(
                found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && found.workUsed() == 0 && found.plan().isEmpty(),
                "Zero search work cannot publish a dense payment");
        int work = 0;
        int visits = 0;
        while (found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && work < MAX_WORK) {
            found = search.advance(Math.min(SLICE, MAX_WORK - work));
            helper.assertTrue(
                    found.workUsed() > 0 && found.workUsed() <= SLICE,
                    "Dense search exceeded or failed to consume its remaining owner slice");
            work += found.workUsed();
            visits++;
        }
        helper.assertTrue(visits > 1, "Dense search must resume across bounded work slices");
        helper.assertValueEqual(
                found.status(),
                RecipePlanner.Status.SELECTED,
                "Dense search completed within the explicit proof work ceiling");
        assertUnpaid(helper, fixture, false);
        var plan = found.plan().orElseThrow();
        helper.assertValueEqual(plan.recipe().id(), RECIPE.toString(), "Locked published recipe selected");
        assertExactDeductions(helper, fixture, plan);
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, 0),
                AtomicRecipeStarter.Result.BUSY,
                "Zero start work cannot commit a dense payment");
        assertUnpaid(helper, fixture, false);
        var started = AtomicRecipeStarter.Result.BUSY;
        int claimed = 0;
        while (started == AtomicRecipeStarter.Result.BUSY && claimed < MAX_WORK) {
            int remaining = Math.min(SLICE, MAX_WORK - claimed);
            started = AtomicRecipeStarter.start(plan, remaining);
            claimed += remaining;
        }
        helper.assertValueEqual(
                started,
                AtomicRecipeStarter.Result.STARTED,
                "Dense exact-address witness reached the ordinary atomic start");
        helper.assertTrue(
                controller.runningRecipe().orElseThrow().recipeId().equals(RECIPE),
                "Atomic start installed the selected paid run");
        assertEmptyInputs(helper, fixture);
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, SLICE),
                AtomicRecipeStarter.Result.ALREADY_RUNNING,
                "Repeating the submitted plan cannot pay it again");
        assertEmptyInputs(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void denseOrdinaryShortageFinishesWithoutPayingAPartialWitness(GameTestHelper helper) {
        assertShortage(helper, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 200)
    public static void denseFactoryShortageFinishesWithoutPayingAPartialWitness(GameTestHelper helper) {
        assertShortage(helper, true);
    }

    private record Fixture(RecipeExecutionTicket ticket, MachineHatchBlockEntity input, RecipeCatalog catalog) {}

    private static Fixture fixture(GameTestHelper helper, boolean factory, boolean shortage) {
        var owner = RecipeResourceRegressionGameTests.build(helper, factory).owner();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
        var saved = new ItemStackHandler(SLOTS);
        for (int slot = shortage ? 1 : 0; slot < SLOTS; slot++) {
            saved.setStackInSlot(slot, namedIron(slot));
        }
        var registries = helper.getLevel().registryAccess();
        var tag = input.saveWithFullMetadata(registries);
        tag.getCompound("mmcece").put("items", saved.serializeNBT(registries));
        input.loadWithComponents(tag, registries);
        helper.assertValueEqual(
                input.resources().inventory().getSlots(),
                SLOTS,
                "Occupied tail slots remain physically readable");
        helper.assertTrue(
                (long) ROWS * (shortage ? SLOTS - 1 : SLOTS) > 32_768,
                "Every row matches enough distinct exact slots to cross the default retained-edge threshold");
        var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
        var catalog = MachineRecipeService.catalogFor(owner).orElseThrow();
        helper.assertValueEqual(
                catalog.definition(RECIPE.toString()).inputs().size(),
                ROWS,
                "Published declaration retains every logical matcher row");

        return new Fixture(ticket, input, catalog);
    }

    private static ItemStack namedIron(int slot) {
        var stack = new ItemStack(Items.IRON_INGOT);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("sparse iron " + slot));

        return stack;
    }

    private static void assertExactDeductions(GameTestHelper helper, Fixture fixture, RecipeStartPlan plan) {
        helper.assertValueEqual(plan.deductions().size(), SLOTS, "One exact debit per physical input slot");
        var seen = new boolean[SLOTS];
        for (var deduction : plan.deductions()) {
            int slot = deduction.slot().slot();
            helper.assertTrue(slot >= 0 && slot < SLOTS && !seen[slot], "Each physical slot appears once");
            seen[slot] = true;
            helper.assertValueEqual(deduction.count(), 1L, "One item reserved at each exact physical address");
            helper.assertTrue(
                    !deduction.key().logicalMatcher() && !deduction.key().ignoresComponents() && deduction.key().matches(fixture.input().resources().inventory().getStackInSlot(slot)),
                    "Payment uses the selected slot's exact components rather than its logical matcher");
        }
    }

    private static void assertShortage(GameTestHelper helper, boolean factory) {
        var fixture = fixture(helper, factory, true);
        var candidate = fixture.catalog().recipes().candidate(RECIPE.toString()).orElseThrow();
        var plan = RecipeStartPlan.prepared(fixture.ticket(), fixture.catalog(), candidate, List.of(), List.of(), 42, null);
        var progress = plan.prepareInputLimit(1, 0);
        helper.assertTrue(
                !progress.complete() && progress.maximum() == 0 && progress.workUsed() == 0,
                "Zero owner work cannot prove a dense shortage");
        progress = plan.prepareInputLimit(1, 1);
        helper.assertTrue(
                !progress.complete() && progress.maximum() == 0 && progress.workUsed() <= 1,
                "One work cannot expose a partial dense maximum or finish the shortage");
        int work = progress.workUsed();
        while (!progress.complete() && work < MAX_WORK) {
            helper.assertValueEqual(progress.maximum(), 0, "Pending admission exposes no partial maximum");
            int remaining = Math.min(SLICE, MAX_WORK - work);
            progress = plan.prepareInputLimit(1, remaining);
            helper.assertTrue(
                    progress.workUsed() > 0 && progress.workUsed() <= remaining,
                    "Dense shortage exceeded or failed to consume its remaining owner slice");
            work += progress.workUsed();
        }
        helper.assertTrue(
                progress.complete() && progress.maximum() == 0,
                "The dense 181-slot inventory cannot satisfy 182 jointly required rows");
        assertUnpaid(helper, fixture, true);
        helper.succeed();
    }

    private static void assertUnpaid(GameTestHelper helper, Fixture fixture, boolean shortage) {
        for (int slot = 0; slot < SLOTS; slot++) {
            var stack = fixture.input().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    shortage && slot == 0 ? stack.isEmpty() : stack.getCount() == 1 && ItemStack.isSameItemSameComponents(stack, namedIron(slot)),
                    "Read-only proof changed physical input slot " + slot);
        }
        if (fixture.ticket().owner() instanceof MachineControllerBlockEntity controller) {
            helper.assertTrue(controller.runningRecipe().isEmpty(), "Read-only proof installed an ordinary run");
        } else {
            helper.assertTrue(
                    ((FactoryControllerBlockEntity) fixture.ticket().owner()).runState().view().isEmpty(),
                    "Read-only proof installed a factory run");
        }
    }

    private static void assertEmptyInputs(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < SLOTS; slot++) {
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(slot).isEmpty(),
                    "Committed payment left or duplicated physical input slot " + slot);
        }
    }
}
