package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Warm count probes retain one captured static mixed problem and exact slices.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class InputAdmissionWarmStartGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:input_admission_warm_start");
    private static final int MAX_WORK = 65_536;

    private InputAdmissionWarmStartGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains("mmcece_adapter")) {
            event.add(RECIPE, RecipeTestDefinitions.decode(declaration(event.registries()), event.registries()));
        }
    }

    @GameTest(template = "empty16", batch = "input_warm_start", timeoutTicks = 200)
    public static void ordinaryWarmAdmissionKeepsFixedInputAcrossRealTicks(GameTestHelper helper) {
        crossTickAdmission(helper, false, 3);
    }

    @GameTest(template = "empty16", batch = "input_warm_start", timeoutTicks = 200)
    public static void factoryWarmAdmissionPaysFixedInputForEachIndependentRun(GameTestHelper helper) {
        crossTickAdmission(helper, true, 1);
    }

    @GameTest(template = "empty16", batch = "input_warm_start", timeoutTicks = 200)
    public static void cursorWarmRetargetKeepsOldSlicesAndRecoveredPaymentCommitsOnce(GameTestHelper helper) {
        var fixture = fixture(helper, false, false);
        var definition = fixture.catalog().definition(RECIPE.toString());
        var cursor = RecipeItemInputAllocation.begin(definition, fixture.ticket(), 1, true);
        resumeCursor(helper, cursor);
        var original = cursor.allocation().orElseThrow();
        var originalDebits = original.deductions(sampled(1));
        helper.assertTrue(cursor.reusable(), "Static mixed cursor retains a reusable completed proof");
        for (int count : new int[] { 3, 2, 4, 1 }) {
            cursor.retarget(count);
            helper.assertTrue(!cursor.complete(), "Changing demand requires budgeted continuation");
            helper.assertValueEqual(cursor.advance(0), 0, "Zero warm work leaves the new demand pending");
            resumeCursor(helper, cursor);
            helper.assertValueEqual(cursor.allocation().isPresent(), count <= 3, "Retargeted physical capacity");
            if (cursor.allocation().isPresent()) {
                assertExactDebits(helper, fixture, cursor.allocation().orElseThrow().deductions(sampled(count)), count);
            }
            helper.assertValueEqual(
                    original.deductions(sampled(1)),
                    originalDebits,
                    "Later warm probes cannot mutate an older completed allocation");
            helper.assertTrue(original.matchesInstances(1), "Older allocation retains its instance count");
            assertUnpaid(helper, fixture);
        }
        var ordinary = (MachineControllerBlockEntity) fixture.ticket().owner();
        var search = RecipeSearch.begin(ordinary, fixture.catalog(), Set.of(RECIPE.toString())).orElseThrow();
        var found = search.advance(0);
        int work = 0;
        while (found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && work < MAX_WORK) {
            found = search.advance(32);
            helper.assertTrue(found.workUsed() > 0 && found.workUsed() <= 32, "Search uses its remaining owner slice");
            work += found.workUsed();
        }
        helper
                .assertValueEqual(found.status(), RecipePlanner.Status.SELECTED, "Recovered static recipe remains searchable");
        var plan = found.plan().orElseThrow();
        var paid = assertExactDebits(helper, fixture, plan.deductions(), 1);
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, 0),
                AtomicRecipeStarter.Result.BUSY,
                "No start work cannot consume the recovered payment");
        var result = AtomicRecipeStarter.Result.BUSY;
        for (int visits = 0; result == AtomicRecipeStarter.Result.BUSY && visits < MAX_WORK / 32; visits++) {
            result = AtomicRecipeStarter.start(plan, 32);
        }
        helper.assertValueEqual(
                result,
                AtomicRecipeStarter.Result.STARTED,
                "Recovered witness reaches the unique transaction");
        int[] before = { 3, 4, 3, 1 };
        for (int slot = 0; slot < before.length; slot++) {
            helper.assertValueEqual(
                    (long) fixture.input().resources().inventory().getStackInSlot(slot).getCount(),
                    before[slot] - paid.getOrDefault(slot, 0L),
                    "Committed exact physical deduction");
        }
        helper.assertTrue(ordinary.runningRecipe().orElseThrow().recipeId().equals(RECIPE), "Selected paid run installed");
        helper.assertValueEqual(
                AtomicRecipeStarter.start(plan, 32),
                AtomicRecipeStarter.Result.ALREADY_RUNNING,
                "Recovered payment cannot be submitted a second time");
        for (int slot = 0; slot < before.length; slot++) {
            helper.assertValueEqual(
                    (long) fixture.input().resources().inventory().getStackInSlot(slot).getCount(),
                    before[slot] - paid.getOrDefault(slot, 0L),
                    "Repeated submission preserves the first payment");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "input_warm_start", timeoutTicks = 200)
    public static void warmProofCannotBypassSelectorsOrAChangedSource(GameTestHelper helper) {
        var fixture = fixture(helper, false, true);
        var source = declaration(helper.getLevel().registryAccess());
        source.getAsJsonArray("inputs").get(1).getAsJsonObject().addProperty("selector", "missing");
        var isolated = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(source, helper.getLevel().registryAccess()));
        var cursor = RecipeItemInputAllocation.begin(isolated, fixture.ticket(), 1, true);
        resumeCursor(helper, cursor);
        helper.assertTrue(
                cursor.allocation().isEmpty() && cursor.reusable(),
                "Missing exact selector is a reusable failed proof");
        cursor.retarget(2);
        resumeCursor(helper, cursor);
        helper.assertTrue(cursor.allocation().isEmpty(), "Warm retarget cannot use another selector's component key");
        assertUnpaid(helper, fixture);
        var plan = inputPlan(fixture);
        var pending = plan.prepareInputLimit(7, 1);
        helper.assertTrue(!pending.complete() && pending.maximum() == 0, "Source test leaves a probe pending");
        fixture.input().resources().inventory().setStackInSlot(0, namedIron("A", 2));
        try {
            plan.prepareInputLimit(7, 32);
            helper.fail("A changed source resumed the retained old capacity proof");
        } catch (UpgradeRecipeCheckHandlers.StaleException expected) {
            // The owner must capture a fresh ticket after a physical source change.
        }
        helper.assertValueEqual(
                fixture.input().resources().inventory().getStackInSlot(0).getCount(),
                2,
                "Rejected old proof leaves replacement stock unchanged");
        helper.assertTrue(
                ((MachineControllerBlockEntity) fixture.ticket().owner()).runningRecipe().isEmpty(),
                "Invalidating the warm proof installs no run");
        helper.succeed();
    }

    private record Fixture(RecipeExecutionTicket ticket, MachineHatchBlockEntity input, RecipeCatalog catalog) {}

    private static JsonObject declaration(HolderLookup.Provider registries) {
        var source = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"parallelized":false,
                 "inputs":[
                   {"amount":2,"selector":"",
                    "ingredient":{"kind":"item","id":"minecraft:iron_ingot"},"allocation":"mixed"},
                   {"stack":{"id":"minecraft:iron_ingot"},"amount":1,"selector":"","allocation":"mixed"},
                   {"amount":1,"selector":"","parallel_unaffected":true,
                    "ingredient":{"kind":"item","id":"minecraft:gold_ingot"},"allocation":"mixed"}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var exact = ItemStack.SINGLE_ITEM_CODEC
                .encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), namedIron("B", 1)).getOrThrow();
        var row = source.getAsJsonArray("inputs").get(1).getAsJsonObject();
        row.remove("stack");
        var ingredient = new JsonObject();
        ingredient.addProperty("kind", "exact");
        ingredient.add("stack", exact.deepCopy());
        row.add("ingredient", ingredient);

        return source;
    }

    private static Fixture fixture(GameTestHelper helper, boolean factory, boolean blockOutputs) {
        var owner = RecipeResourceRegressionGameTests.build(helper, factory).owner();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
        int slotCount = Math.max(4, input.resources().inventory().getSlots());
        var saved = new ItemStackHandler(slotCount);
        saved.setStackInSlot(0, namedIron("A", 3));
        saved.setStackInSlot(1, namedIron("B", 4));
        saved.setStackInSlot(2, namedIron("C", 3));
        saved.setStackInSlot(3, new ItemStack(Items.GOLD_INGOT));
        var registries = helper.getLevel().registryAccess();
        var tag = input.saveWithFullMetadata(registries);
        tag.getCompound("mmcece").put("items", saved.serializeNBT(registries));
        input.loadWithComponents(tag, registries);
        helper.assertValueEqual(
                input.resources().inventory().getSlots(),
                slotCount,
                "Configured slots and occupied tail stay readable");
        if (blockOutputs) {
            var output = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(1, 0, 1));
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
            }
        }

        return new Fixture(
                RecipeExecutionTicket.capture(owner).orElseThrow(),
                input,
                MachineRecipeService.catalogFor(owner).orElseThrow());
    }

    private static ItemStack namedIron(String name, int count) {
        var stack = new ItemStack(Items.IRON_INGOT, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("warm " + name));

        return stack;
    }

    private static RecipeStartPlan inputPlan(Fixture fixture) {
        return RecipeStartPlan.prepared(
                fixture.ticket(),
                fixture.catalog(),
                fixture.catalog().recipes().candidate(RECIPE.toString()).orElseThrow(),
                List.of(),
                List.of(),
                42,
                null);
    }

    private static void crossTickAdmission(GameTestHelper helper, boolean factory, int expected) {
        var placed = fixture(helper, factory, true);
        // Placement and NBT restoration precede the first ordinary owner tick.
        // Capture the tested plan only after that initialization has settled, just
        // as the existing cross-tick admission fixtures do. All later probes keep
        // this same plan and its original source fences.
        helper.runAfterDelay(2, () -> {
            settle(helper, placed.ticket().owner());
            var fixture = new Fixture(
                    RecipeExecutionTicket.captureForSearch(placed.ticket().owner()).orElseThrow(),
                    placed.input(),
                    MachineRecipeService.catalogFor(placed.ticket().owner()).orElseThrow());
            assertUnpaid(helper, fixture);
            beginCrossTickAdmission(helper, fixture, expected);
        });
    }

    private static void beginCrossTickAdmission(GameTestHelper helper, Fixture fixture, int expected) {
        var plan = inputPlan(fixture);
        var zero = plan.prepareInputLimit(7, 0);
        helper.assertTrue(
                !zero.complete() && zero.maximum() == 0 && zero.workUsed() == 0,
                "Unproved warm input capacity cannot complete without work");
        var first = plan.prepareInputLimit(7, 1);
        helper.assertTrue(
                !first.complete() && first.maximum() == 0 && first.workUsed() <= 1,
                "One work leaves the multi-probe search pending");
        resumeAdmission(helper, fixture, plan, expected, helper.getLevel().getGameTime(), 0);
    }

    private static void settle(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 200; visit++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(helper.getLevel())) {
                return;
            }
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.fail("Warm admission fixture structure did not settle");
    }

    private static void resumeAdmission(GameTestHelper helper, Fixture fixture, RecipeStartPlan plan, int expected, long started, int visits) {
        helper.runAfterDelay(1, () -> {
            helper.assertTrue(helper.getLevel().getGameTime() > started, "Warm probes cross a real owner tick");
            helper.assertTrue(
                    plan.factoryPlanningCurrent(),
                    "Warm plan lost its original source before continuation: " + plan.sourceInvalidation());
            var progress = plan.prepareInputLimit(7, 16);
            helper.assertTrue(
                    progress.workUsed() <= 16 && (progress.complete() || progress.maximum() == 0),
                    "Pending warm probes neither expose partial maxima nor reopen their work budget");
            assertUnpaid(helper, fixture);
            if (!progress.complete()) {
                helper.assertTrue(visits < 160, "Warm multi-probe admission exceeds its explicit tick ceiling");
                resumeAdmission(helper, fixture, plan, expected, started, visits + 1);
            } else {
                helper.assertValueEqual(progress.maximum(), expected, "Warm maximum retains instance and fixed-input rules");
                var cached = plan.prepareInputLimit(1, 0);
                helper.assertTrue(
                        cached.complete() && cached.maximum() == 1 && cached.workUsed() == 0,
                        "Completed warm proof answers a smaller request without another probe");
                helper.succeed();
            }
        });
    }

    private static void resumeCursor(GameTestHelper helper, RecipeItemInputAllocation.Cursor cursor) {
        int used = 0;
        while (!cursor.complete() && used < MAX_WORK) {
            int work = cursor.advance(16);
            helper.assertTrue(work > 0 && work <= 16, "Warm cursor respects its remaining owner slice");
            used += work;
        }
        helper.assertTrue(cursor.complete(), "Warm cursor completes within its explicit proof ceiling");
    }

    private static long[] sampled(int instances) {
        return new long[] { 2L * instances, instances, 1 };
    }

    private static Map<Integer, Long> assertExactDebits(GameTestHelper helper, Fixture fixture, List<RecipeStartPlan.Deduction> deductions, int instances) {
        var debits = new HashMap<Integer, Long>();
        long total = 0;
        for (var deduction : deductions) {
            int slot = deduction.slot().slot();
            helper.assertTrue(
                    slot >= 0 && slot < 4 && deduction.count() > 0 && !deduction.key().logicalMatcher() && !deduction.key().ignoresComponents() && deduction.key().selector().isEmpty() && deduction.key().matches(fixture.input().resources().inventory().getStackInSlot(slot)),
                    "Warm witness authorizes only actual exact component keys in its selector");
            debits.merge(slot, deduction.count(), Math::addExact);
            helper.assertTrue(
                    debits.get(slot) <= fixture.input().resources().inventory().getStackInSlot(slot).getCount(),
                    "Warm rows share each physical capacity only once");
            total += deduction.count();
        }
        helper.assertValueEqual(total, 3L * instances + 1, "Aggregate ordinary demand retains one fixed gold payment");
        helper
                .assertTrue(debits.getOrDefault(1, 0L) >= instances, "The exact B row retains its required component quantity");
        helper.assertValueEqual(debits.getOrDefault(3, 0L), 1L, "Fixed gold input is paid once in the aggregate");

        return debits;
    }

    private static void assertUnpaid(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < 3; slot++) {
            var expected = namedIron(String.valueOf((char) ('A' + slot)), slot == 1 ? 4 : 3);
            var actual = fixture.input().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    ItemStack.isSameItemSameComponents(actual, expected) && actual.getCount() == expected.getCount(),
                    "Warm proof leaves physical named iron unchanged");
        }
        helper.assertTrue(
                fixture.input().resources().inventory().getStackInSlot(3).is(Items.GOLD_INGOT) && fixture.input().resources().inventory().getStackInSlot(3).getCount() == 1,
                "Warm proof leaves fixed gold unchanged");
        if (fixture.ticket().owner() instanceof MachineControllerBlockEntity ordinary) {
            helper.assertTrue(ordinary.runningRecipe().isEmpty(), "Read-only warm admission installs no ordinary run");
        } else {
            helper.assertTrue(
                    ((FactoryControllerBlockEntity) fixture.ticket().owner()).runState().view().isEmpty(),
                    "Read-only warm admission installs no factory run");
        }
    }
}
