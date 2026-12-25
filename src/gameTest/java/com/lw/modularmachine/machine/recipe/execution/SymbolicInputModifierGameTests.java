package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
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

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Real symbolic prototype selection feeds the existing unique start
 * transaction.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_i1_symbolic_modifier")
@PrefixGameTestTemplate(false)
public final class SymbolicInputModifierGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:symbolic_input_modifier");
    private static final ResourceLocation MODIFIER = ResourceLocation.parse("mmcece_test:select_real_prototype");
    private static final String THREAD = "symbolic_input_modifier";

    private SymbolicInputModifierGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .contains("mmcece_i1_symbolic_modifier")) {
            event.add(RECIPE, RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_recipe_resources","duration":5,
                     "inputs":[{"ingredient":{"kind":"any_of","values":[
                       {"kind":"item","id":"minecraft:iron_ingot"},
                       {"kind":"item","id":"minecraft:gold_ingot"}]},"amount":1},
                       {"stack":{"id":"minecraft:iron_ingot"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "item_callbacks":[{"io":"input","row":0,"modifiers":["mmcece_test:select_real_prototype"]}]}
                    """).getAsJsonObject(), event.registries()));
        }
    }

    @GameTest(template = "empty16")
    public static void ordinarySymbolicModifierSelectsRealComponentsAndPaysOnce(GameTestHelper helper) {
        checkStart(helper, false);
    }

    @GameTest(template = "empty16")
    public static void factorySymbolicModifierUsesTheSameChosenKeyForItsPaidBatch(GameTestHelper helper) {
        checkStart(helper, true);
    }

    private static void checkStart(GameTestHelper helper, boolean factory) {
        var owner = RecipeResourceRegressionGameTests.build(helper, factory).owner();
        try {
            var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
            var inventory = input.resources().inventory();
            int count = factory ? 2 : 1;
            inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, count));
            inventory.setStackInSlot(1, namedGold("A", 1));
            inventory.setStackInSlot(2, namedGold("B", count * 2));
            if (factory) {
                ((FactoryControllerBlockEntity) owner).threadConfiguration().replaceThreads(
                        List.of(
                                new FactoryThreadState(
                                        THREAD,
                                        owner.structureMachineId(),
                                        RECIPE,
                                        true,
                                        0,
                                        2,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1))));
            }
            var seen = new ArrayList<String>();
            RecipeItemCallbackService.registerInputModifier(MODIFIER, (context, prototype) -> {
                helper.assertValueEqual(context.row(), 0, "Ordinary row index remains unchanged");
                helper.assertValueEqual(context.amount(), 1L, "Each branch starts with its original declared demand");
                seen.add(prototype.getHoverName().getString());
                return new RecipeItemCallbacks.ItemRequirement(prototype.copyWithCount(1), 2);
            });
            var catalog = MachineRecipeService.catalogFor(owner)
                    .orElseThrow(() -> new IllegalStateException("Published symbolic modifier catalog is unavailable"));
            if (factory) {
                var controller = (FactoryControllerBlockEntity) owner;
                helper.assertTrue(
                        controller.scheduler().channel(THREAD) != null,
                        "Configured symbolic factory thread remains installed");
                helper.assertTrue(
                        MachineRecipeService.catalogForFactory(controller, THREAD, catalog).isPresent(),
                        "Configured symbolic factory thread has a current effective catalog");
                helper.assertTrue(
                        RecipeExecutionTicket.captureForSearch(owner).isPresent(),
                        "Configured symbolic factory retains a fresh structure/resource capture");
            }
            var search = factory ? RecipeSearch
                    .beginFactory((FactoryControllerBlockEntity) owner, THREAD, catalog, Set.of(RECIPE.toString())).orElseThrow(
                            () -> new IllegalStateException("Factory symbolic modifier search is unavailable")) :
                    RecipeSearch
                            .begin(owner, catalog, Set.of(RECIPE.toString()))
                            .orElseThrow(() -> new IllegalStateException("Ordinary symbolic modifier search is unavailable"));
            var result = search.advance(0);
            for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 65_536; visit++) {
                result = search.advance(1);
                helper.assertTrue(result.workUsed() <= 1, "Prototype expansion shares the one-work owner slice");
                helper.assertValueEqual(inventory.getStackInSlot(0).getCount(), count, "Search never pays iron");
                helper.assertValueEqual(inventory.getStackInSlot(2).getCount(), count * 2, "Search never pays selected gold");
            }
            helper.assertValueEqual(
                    result.status(),
                    RecipePlanner.Status.SELECTED,
                    "Symbolic input modifier remains searchable");
            var plan = result.plan().orElseThrow(() -> new IllegalStateException("Selected symbolic search has no plan"));
            var effective = plan.preparedInputDefinition()
                    .orElseThrow(() -> new IllegalStateException("Selected symbolic plan has no prepared definition")).inputs()
                    .getFirst();
            helper.assertTrue(
                    effective.matcher().isEmpty() && ItemStack.isSameItemSameComponents(effective.ingredientStack(), namedGold("B", 1)) && effective.amount() == 2,
                    "Modifier receives and freezes the actual payable component key");
            helper.assertTrue(
                    seen.contains("modifier candidate A") && seen.contains("modifier candidate B"),
                    "An insufficient earlier component key yields to the next physical candidate");
            helper.assertTrue(
                    catalog.definition(RECIPE.toString()).inputs().getFirst().matcher().isPresent(),
                    "Branch preparation leaves the published symbolic source unchanged");
            if (factory) {
                var controller = (FactoryControllerBlockEntity) owner;
                var started = FactoryParallelStarter.Result.CHECK_PENDING;
                for (int visit = 0; started == FactoryParallelStarter.Result.CHECK_PENDING && visit < 1024; visit++) {
                    started = FactoryParallelStarter.commit(controller, THREAD, plan, 2, 32);
                }
                helper.assertValueEqual(
                        started,
                        FactoryParallelStarter.Result.STARTED,
                        "Factory commits both exact-key payments atomically");
                helper.assertValueEqual(controller.runSet(THREAD).runs().size(), 2, "Both independent paid runs are installed");
            } else {
                var started = AtomicRecipeStarter.Result.BUSY;
                for (int visit = 0; started == AtomicRecipeStarter.Result.BUSY && visit < 1024; visit++) {
                    started = AtomicRecipeStarter.start(plan, 32);
                }
                helper.assertValueEqual(started, AtomicRecipeStarter.Result.STARTED, "Ordinary exact-key payment commits");
                helper.assertValueEqual(
                        AtomicRecipeStarter.start(plan, 32),
                        AtomicRecipeStarter.Result.ALREADY_RUNNING,
                        "Reusing the selected branch cannot pay twice");
            }
            helper.assertTrue(
                    inventory.getStackInSlot(0).isEmpty() && inventory.getStackInSlot(2).isEmpty(),
                    "Only the complete modified demand and the independent exact row are paid");
            helper.assertValueEqual(
                    inventory.getStackInSlot(1).getCount(),
                    1,
                    "Insufficient earlier component key remains untouched");
        } finally {
            helper.getLevel().removeBlock(owner.structurePosition(), false);
            RecipeItemCallbackService.removeInputModifier(MODIFIER);
        }
        helper.succeed();
    }

    private static ItemStack namedGold(String name, int count) {
        var stack = new ItemStack(Items.GOLD_INGOT, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("modifier candidate " + name));

        return stack;
    }
}
