package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real KubeJS tag publication and search proof; not a production reproduction.
 */
@GameTestHolder("mmcece_kubejs_search_e2e")
@PrefixGameTestTemplate(false)
public final class KubeJSRecipeSearchGameTests {

    private static final ResourceLocation RECIPE = ResourceLocation.parse("kubejs:search_tag_e2e");
    private static volatile boolean alternate;

    private KubeJSRecipeSearchGameTests() {}

    public static String tagMember() {
        return alternate ? "minecraft:feather" : "minecraft:brick";
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void kubejsTagSnapshotReachesSearchAndReloads(GameTestHelper helper) {
        if (!Boolean.getBoolean("mmcece.test.kubejsSearchE2E")) {
            helper.succeed();
            return;
        }
        alternate = false;
        var server = helper.getLevel().getServer();
        settle(helper, () -> {
            var ticket = RecipeResourceRegressionGameTests.build(helper, false);
            var owner = (MachineControllerBlockEntity) ticket.owner();
            var published = MachineRecipeService.definition(server, RECIPE);
            helper.assertTrue(published.isPresent(), "KubeJS tag recipe was not published");
            var effective = MachineRecipeService.catalogFor(owner);
            helper.assertTrue(effective.isPresent(), "KubeJS catalog was not available");
            runSearch(helper, owner, effective.orElseThrow(), Items.BRICK, "initial tag member", false);
            alternate = true;
            server.reloadResources(server.getPackRepository().getSelectedIds()).whenComplete((ignored, failure) -> {
                server.execute(() -> {
                    if (failure != null) {
                        helper.fail("KubeJS tag reload failed: " + failure);
                        return;
                    }
                    helper.runAfterDelay(2, () -> {
                        try {
                            settleStructure(helper, owner);
                            var reloaded = MachineRecipeService.catalogFor(owner);
                            helper.assertTrue(reloaded.isPresent(), "Reloaded KubeJS catalog was not available");
                            var definition = MachineRecipeService.definition(server, RECIPE).orElseThrow();
                            var resolvedMember = definition.ingredientArrays().inputs().getFirst().alternatives().getFirst().item()
                                    .orElseThrow();
                            helper.assertTrue(
                                    resolvedMember.is(Items.FEATHER),
                                    "Reloaded tag member did not reach the published choice");
                            runSearch(helper, owner, reloaded.orElseThrow(), Items.FEATHER, "reloaded tag member", true);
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
                                helper.assertTrue(producedStone, "Reloaded KubeJS tag recipe did not finish: " + outputState);
                                helper.succeed();
                            });
                        } catch (RuntimeException failureAfterReload) {
                            helper.fail("KubeJS tag search after reload failed: " + failureAfterReload);
                        }
                    });
                });
            });
        });
    }

    private static void runSearch(GameTestHelper helper, MachineControllerBlockEntity owner, RecipeCatalog catalog, Item item, String phase, boolean expectStart) {
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
        input.resources().inventory().setStackInSlot(0, new ItemStack(item));
        var fluidInput = (MachineHatchBlockEntity) helper.getLevel()
                .getBlockEntity(owner.structurePosition().offset(0, 1, 1));
        setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 100));
        var search = RecipeSearch.begin(owner, catalog)
                .orElseThrow(() -> new IllegalStateException("Search unavailable during " + phase));
        var result = search.advance(128);
        for (int tick = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && tick < 160; tick++) {
            result = search.advance(128);
        }
        helper.assertTrue(
                result.status() == RecipePlanner.Status.SELECTED,
                "KubeJS tag search did not select during " + phase + ": " + result.status());
        helper.assertTrue(
                result.plan().orElseThrow().recipe().id().equals(RECIPE.toString()),
                "Wrong recipe selected during " + phase);
        if (expectStart) {
            var started = result.plan().orElseThrow().start(512);
            helper.assertTrue(started.committed(), "Reloaded KubeJS tag plan did not commit");
        }
    }

    private static void settle(GameTestHelper helper, Runnable action) {
        helper.runAfterDelay(2, () -> {
            try {
                action.run();
            } catch (RuntimeException failure) {
                helper.fail("KubeJS tag search fixture failed: " + failure);
            }
        });
    }

    private static void settleStructure(GameTestHelper helper, StructureService.StructureSubject owner) {
        var level = (ServerLevel) owner.structureLevel();
        StructureService.register(owner);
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
