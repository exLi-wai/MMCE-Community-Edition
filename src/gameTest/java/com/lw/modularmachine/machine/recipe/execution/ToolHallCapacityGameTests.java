package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Matching subsets can prove tool shortages even when total operations fit. */
@GameTestHolder("mmcece_chemical_search_binding")
@PrefixGameTestTemplate(false)
public final class ToolHallCapacityGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:tool_hall_shortage");
    private static final int MAX_WORK = 8192;

    private ToolHallCapacityGameTests() {}

    @GameTest(template = "empty16", batch = "tool_hall_capacity", timeoutTicks = 100)
    public static void ordinarySearchProvesThePickaxeSubsetShortage(GameTestHelper helper) {
        withFixture(helper, false, fixture -> {
            var search = RecipeSearch.begin(fixture.ticket().owner(), fixture.catalog(), Set.of(RECIPE.toString()))
                    .orElseThrow();
            var result = search.advance(0);
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.workUsed() == 0 && result.plan().isEmpty(),
                    "Zero work cannot prove the matching subset shortage");
            int work = 0;
            while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && work < MAX_WORK) {
                result = search.advance(1);
                helper.assertTrue(
                        result.workUsed() > 0 && result.workUsed() <= 1,
                        "Tool subset search respects the remaining owner work");
                work += result.workUsed();
            }
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.NO_MATCH && !search.allocationInconclusive(),
                    "Eleven pickaxe rows cannot share ten pickaxes despite two spare swords");
            assertUnchanged(helper, fixture);
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "tool_hall_capacity", timeoutTicks = 100)
    public static void factoryBatchAdmissionProvesTheSameMatchingSubsetShortage(GameTestHelper helper) {
        withFixture(helper, true, fixture -> {
            var candidate = fixture.catalog().recipes().candidate(RECIPE.toString()).orElseThrow();
            var plan = RecipeStartPlan
                    .prepared(fixture.ticket(), fixture.catalog(), candidate, List.of(), List.of(), 42, null);
            var result = plan.prepareInputLimit(1, 0);
            helper.assertTrue(
                    !result.complete() && result.maximum() == 0 && result.workUsed() == 0,
                    "Zero work cannot publish a batch shortage");
            int work = 0;
            while (!result.complete() && work < MAX_WORK) {
                helper.assertValueEqual(result.maximum(), 0, "Pending batch exposes no partial capacity");
                result = plan.prepareInputLimit(1, 1);
                helper.assertTrue(
                        result.workUsed() > 0 && result.workUsed() <= 1,
                        "Factory subset admission respects the remaining owner work");
                work += result.workUsed();
            }
            helper.assertTrue(
                    result.complete() && result.maximum() == 0,
                    "Factory input admission terminates with the proved subset shortage");
            assertUnchanged(helper, fixture);
            helper.succeed();
        });
    }

    private record Fixture(RecipeExecutionTicket ticket, MachineHatchBlockEntity input, RecipeCatalog catalog) {}

    private static void withFixture(GameTestHelper helper, boolean factory, Consumer<Fixture> test) {
        var owner = RecipeResourceRegressionGameTests.build(helper, factory).owner();
        var position = owner.structurePosition().offset(-1, 0, 1);
        helper.getLevel()
                .setBlockAndUpdate(position, MachineRegistries.HATCHES.get("item_input_bus_huge").get().defaultBlockState());
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
        helper
                .assertTrue(input.resources().inventory().getSlots() >= 12, "Tool Hall fixture has twelve physical tool slots");
        for (int slot = 0; slot < 12; slot++) {
            input.resources().inventory()
                    .setStackInSlot(slot, new ItemStack(slot < 10 ? Items.WOODEN_PICKAXE : Items.WOODEN_SWORD));
        }
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            var ticket = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
            var source = JsonParser.parseString("""
                    {"machine":"mmcece:test_recipe_resources","duration":20,"inputs":[],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "item_payments":{"tools":[]}}
                    """).getAsJsonObject();
            var inputs = source.getAsJsonArray("inputs");
            var tools = source.getAsJsonObject("item_payments").getAsJsonArray("tools");
            for (int row = 0; row < 12; row++) {
                String item = row < 11 ? "minecraft:wooden_pickaxe" : "minecraft:wooden_sword";
                inputs.add(JsonParser.parseString("""
                        {"stack":{"id":"%s"},"amount":1}
                        """.formatted(item)));
                tools.add(JsonParser.parseString("""
                        {"row":%d,"durability":1000}
                        """.formatted(row)));
            }
            var definition = RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess());
            var candidate = definition.compile(RECIPE, helper.getLevel().registryAccess());
            var catalog = RecipeCatalog.fromDefinitions(
                    owner.structureMachineId(),
                    List.of(candidate),
                    Map.of(RECIPE.toString(), definition),
                    () -> true,
                    null,
                    List.of());
            test.accept(new Fixture(ticket, input, catalog));
        });
    }

    private static void settle(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 200; visit++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(helper.getLevel())) {
                return;
            }
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.fail("Tool Hall fixture structure did not settle");
    }

    private static void assertUnchanged(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < 12; slot++) {
            var stack = fixture.input().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    stack.is(slot < 10 ? Items.WOODEN_PICKAXE : Items.WOODEN_SWORD) && stack.getCount() == 1 && stack.getDamageValue() == 0,
                    "Tool subset proof preserves physical count and durability at slot " + slot);
        }
        if (fixture.ticket().owner() instanceof MachineControllerBlockEntity ordinary) {
            helper.assertTrue(ordinary.runningRecipe().isEmpty(), "Tool subset proof installs no ordinary run");
        } else {
            helper.assertTrue(
                    ((FactoryControllerBlockEntity) fixture.ticket().owner()).runState().view().isEmpty(),
                    "Tool subset proof installs no factory run");
        }
    }
}
