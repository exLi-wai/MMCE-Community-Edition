package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Set;

/**
 * Real KubeJS tag publication through catalog search and one startup payment.
 */
@GameTestHolder("mmcece_kubejs_search")
@PrefixGameTestTemplate(false)
public final class KubeJSSearchTagGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("kubejs:search_tag_e2e");

    private KubeJSSearchTagGameTests() {}

    @GameTest(templateNamespace = "mmcece_search_liveness", template = "empty16", timeoutTicks = 512)
    public static void kubejs_tag_snapshot_reaches_budgeted_search_and_start(GameTestHelper helper) {
        if (!Boolean.getBoolean("mmcece.test.kubejsSearch")) {
            helper.succeed();
            return;
        }
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var owner = (MachineControllerBlockEntity) ticket.owner();
        // The regression fixture seeds dirt so its normal recipe can be captured.
        // Clear that seed and any eagerly produced output before taking the
        // KubeJS-specific search proof; otherwise the live machine legitimately
        // advances its output revision while this bounded search is suspended.
        hatch(helper, ticket, HatchKind.ITEM_INPUT).resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
        hatch(helper, ticket, HatchKind.ITEM_OUTPUT).resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
        helper.runAfterDelay(2, () -> {
            settleStructure(helper, owner);
            var catalog = MachineRecipeService.catalogFor(owner).orElse(null);
            helper.assertTrue(catalog != null, "KubeJS catalog was not published");
            var definition = MachineRecipeService.definition(helper.getLevel().getServer(), RECIPE).orElse(null);
            helper.assertTrue(definition != null, "KubeJS tag recipe was not published");
            helper.assertTrue(
                    definition.ingredientArrays().inputs().stream().anyMatch(
                            group -> group.alternatives().stream()
                                    .anyMatch(choice -> choice.item().orElse(ItemStack.EMPTY).is(Items.BRICK))),
                    "Published KubeJS tag did not resolve its brick member");
            var input = hatch(helper, ticket, HatchKind.ITEM_INPUT);
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.BRICK));
            var search = RecipeSearch.begin(owner, catalog, Set.of(RECIPE.toString())).orElse(null);
            helper.assertTrue(search != null, "Search could not start from the published KubeJS catalog");
            // The live controller would otherwise begin the same recipe on the next
            // server tick while this focused proof intentionally holds its own plan.
            // The independent search-liveness fixture covers resumable one-unit
            // budgets; this real KubeJS bridge runs the bounded search and payment in
            // one server callback so the machine cannot race that proof.
            RecipeSearch.Result result = search.advance(4096);
            helper
                    .assertTrue(result.status() == RecipePlanner.Status.SELECTED, "KubeJS tag search failed: " + result.status());
            RecipeStartPlan plan = result.plan().orElseThrow();
            var started = plan.start(4096);
            helper.assertTrue(started.committed(), "KubeJS tag recipe did not commit: " + started);
            helper.assertTrue(
                    hatch(helper, ticket, HatchKind.ITEM_INPUT).resources().inventory().getStackInSlot(0).isEmpty(),
                    "Tag input was not paid");
            // Outputs are committed when the paid run completes (the fixture recipe
            // duration is 20 ticks), so verify the actual production boundary after
            // the run has had time to finish.
            helper.runAfterDelay(25, () -> {
                var output = hatch(helper, ticket, HatchKind.ITEM_OUTPUT).resources().inventory();
                boolean producedStone = false;
                StringBuilder outputState = new StringBuilder();
                for (int slot = 0; slot < output.getSlots(); slot++) {
                    var stack = output.getStackInSlot(slot);
                    if (!stack.isEmpty()) {
                        outputState.append(slot).append('=').append(stack).append(' ');
                    }
                    producedStone |= stack.is(Items.STONE);
                }
                helper.assertTrue(producedStone, "KubeJS tag recipe did not produce stone: " + outputState);
                helper.succeed();
            });
        });
    }

    private static void settleStructure(GameTestHelper helper, StructureService.StructureSubject owner) {
        var level = (ServerLevel) owner.structureLevel();
        for (int attempt = 0; attempt < 200; attempt++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(level)) {
                return;
            }
            StructureService.advance(level, 512, 64, 50_000_000L);
        }
        helper.assertTrue(
                owner.structureRegistration() != null && owner.structureRegistration().canCommit(level),
                "KubeJS search fixture structure did not settle");
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var snapshot = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }
}
