package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.StructureService.StructureSubject;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The published matcher, selected physical inputs and paid run share one tool
 * proof.
 */
@GameTestHolder("mmcece_i3_tool_matcher")
@PrefixGameTestTemplate(false)
public final class ToolMatcherPaidRunGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_tag_tool_capacity");
    private static final ResourceLocation TOOL_TAG = ResourceLocation.parse("mmcece_test:tool_choices");
    private static final String THREAD = "tagged_tool";
    private static final int MAX_SEARCH_WORK = 32_768;

    private ToolMatcherPaidRunGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void ordinary_search_and_paid_run_use_the_later_frozen_tag_tool(GameTestHelper helper) {
        var built = RecipeResourceRegressionGameTests.build(helper, false);
        var controller = (MachineControllerBlockEntity) built.owner();
        var input = replaceInputWithLargeBus(helper, controller);
        var catalog = catalog(helper, controller);
        assertTagOrder(helper, catalog);
        input.resources().inventory().setStackInSlot(0, namedIronPickaxe("first physical tool"));

        var shortage = search(helper, controller, catalog);
        helper.assertValueEqual(
                shortage.status(),
                RecipePlanner.Status.NO_MATCH,
                "One physical pickaxe cannot pay both the ordinary row and the durability row");
        assertUnchanged(helper, input);

        input.resources().inventory().setStackInSlot(1, namedIronPickaxe("second physical tool"));
        var selected = search(helper, controller, catalog);
        helper.assertValueEqual(
                selected.status(),
                RecipePlanner.Status.SELECTED,
                "The later frozen tag member must satisfy the tool row");
        var result = AtomicRecipeStarter.start(selected.plan().orElseThrow());
        for (int attempt = 0; attempt < 32 && result == AtomicRecipeStarter.Result.BUSY; attempt++) {
            result = AtomicRecipeStarter.start(selected.plan().orElseThrow());
        }
        helper.assertTrue(result.committed(), "Ordinary tagged-tool run did not commit: " + result);
        assertPaidStacks(helper, input);
        helper.assertTrue(controller.runningRecipe().isPresent(), "Ordinary paid run was not installed");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void factory_search_and_paid_run_use_the_later_frozen_tag_tool(GameTestHelper helper) {
        var built = RecipeResourceRegressionGameTests.build(helper, true);
        var factory = (FactoryControllerBlockEntity) built.owner();
        factory.threadConfiguration().replaceThreads(
                List.of(
                        new FactoryThreadState(
                                THREAD,
                                MACHINE,
                                RECIPE,
                                true,
                                0,
                                1,
                                0,
                                FactoryThreadState.State.IDLE,
                                FactoryThreadState.Reason.NONE,
                                0,
                                UpgradeSnapshot.identity(0))));
        var input = replaceInputWithLargeBus(helper, factory);
        var catalog = catalog(helper, factory);
        assertTagOrder(helper, catalog);
        input.resources().inventory().setStackInSlot(0, namedIronPickaxe("first physical tool"));

        var shortage = search(helper, factory, catalog);
        helper.assertValueEqual(
                shortage.status(),
                RecipePlanner.Status.NO_MATCH,
                "Factory admission cannot count one pickaxe as both ordinary input and a tool");
        assertUnchanged(helper, input);
        helper.assertTrue(factory.runSet(THREAD).runs().isEmpty(), "Rejected factory search installed a run");

        input.resources().inventory().setStackInSlot(1, namedIronPickaxe("second physical tool"));
        var selected = search(helper, factory, catalog);
        helper.assertValueEqual(
                selected.status(),
                RecipePlanner.Status.SELECTED,
                "Factory search must retain the actual later tag member witness");
        var result = FactoryParallelStarter.commit(factory, THREAD, selected.plan().orElseThrow(), 1, 1);
        for (int attempt = 0; attempt < 128 && result == FactoryParallelStarter.Result.CHECK_PENDING; attempt++) {
            result = FactoryParallelStarter.commit(factory, THREAD, selected.plan().orElseThrow(), 1, 32);
        }
        helper.assertValueEqual(result, FactoryParallelStarter.Result.STARTED, "Factory tagged-tool run did not commit");
        assertPaidStacks(helper, input);
        helper.assertValueEqual(factory.runSet(THREAD).runs().size(), 1, "Factory paid run was not installed");
        helper.succeed();
    }

    private static RecipeCatalog catalog(GameTestHelper helper, StructureSubject owner) {
        var catalog = MachineRecipeService.catalogFor(owner).orElseThrow();
        helper.assertTrue(
                catalog.definition(RECIPE.toString()) != null,
                "The native matcher payment fixture was not published");
        return catalog;
    }

    private static void assertTagOrder(GameTestHelper helper, RecipeCatalog catalog) {
        var matcher = catalog.definition(RECIPE.toString()).inputs().get(1).matcher().orElseThrow();
        helper
                .assertTrue(matcher instanceof ItemInputMatcher.Tag, "The paid-run fixture must retain a resolved Tag matcher");
        var tag = (ItemInputMatcher.Tag) matcher;
        helper.assertValueEqual(tag.id(), TOOL_TAG, "Published matcher tag identity");
        helper.assertTrue(
                tag.candidates().getFirst().is(Items.DIAMOND_PICKAXE) && tag.candidates().getLast().is(Items.IRON_PICKAXE),
                "The unavailable first member must precede the physically stocked iron pickaxe");
    }

    private static MachineHatchBlockEntity replaceInputWithLargeBus(GameTestHelper helper, StructureSubject owner) {
        var level = helper.getLevel();
        var position = owner.structurePosition().offset(-1, 0, 1);
        level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get("item_input_bus_huge").get().defaultBlockState());
        for (int attempt = 0; attempt < 200; attempt++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(level)) {
                break;
            }
            StructureService.advance(level, 512, 64, 50_000_000L);
        }
        helper.assertTrue(
                RecipeExecutionTicket.capture(owner).isPresent(),
                "Replacing the input bus invalidated the test controller structure");
        return (MachineHatchBlockEntity) level.getBlockEntity(position);
    }

    private static RecipeSearch.Result search(GameTestHelper helper, MachineControllerBlockEntity controller, RecipeCatalog catalog) {
        var search = RecipeSearch.begin(controller, catalog, Set.of(RECIPE.toString())).orElseThrow();
        return finishSearch(helper, search);
    }

    private static RecipeSearch.Result search(GameTestHelper helper, FactoryControllerBlockEntity factory, RecipeCatalog catalog) {
        var search = RecipeSearch.beginFactory(factory, THREAD, catalog, Set.of(RECIPE.toString())).orElseThrow();
        return finishSearch(helper, search);
    }

    private static RecipeSearch.Result finishSearch(GameTestHelper helper, RecipeSearch search) {
        var result = search.advance(0);
        helper.assertValueEqual(result.workUsed(), 0, "Zero work cannot prove a tool candidate");
        for (int work = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && work < MAX_SEARCH_WORK;) {
            result = search.advance(1);
            helper.assertTrue(
                    result.workUsed() > 0 && result.workUsed() <= 1,
                    "Tag tool search must respect the owner's remaining work");
            work += result.workUsed();
        }
        helper.assertTrue(
                result.status() != RecipePlanner.Status.BUDGET_EXHAUSTED,
                "Tag tool search exhausted its bounded test work");

        return result;
    }

    private static ItemStack namedIronPickaxe(String name) {
        var result = new ItemStack(Items.IRON_PICKAXE);
        result.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return result;
    }

    private static void assertUnchanged(GameTestHelper helper, MachineHatchBlockEntity input) {
        helper.assertTrue(
                input.resources().inventory().getStackInSlot(0).is(Items.IRON_PICKAXE) && input.resources().inventory().getStackInSlot(0).getDamageValue() == 0 && input.resources().inventory().getStackInSlot(1).isEmpty(),
                "Rejected joint capacity proof changed tool items or durability");
    }

    private static void assertPaidStacks(GameTestHelper helper, MachineHatchBlockEntity input) {
        var retained = new ArrayList<ItemStack>();
        for (int slot = 0; slot < input.resources().inventory().getSlots(); slot++) {
            var stack = input.resources().inventory().getStackInSlot(slot);
            if (!stack.isEmpty()) {
                retained.add(stack);
            }
        }
        helper.assertValueEqual(
                retained.size(),
                1,
                "The ordinary item and tool payment must reserve distinct physical pickaxes");
        var paidTool = retained.getFirst();
        helper.assertTrue(
                paidTool.is(Items.IRON_PICKAXE) && paidTool.getCount() == 1 && paidTool.getDamageValue() == 5 && paidTool.has(DataComponents.CUSTOM_NAME),
                "Exactly one later tag candidate paid durability without losing its unrelated components");
    }
}
