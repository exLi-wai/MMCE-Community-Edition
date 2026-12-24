package com.lw.modularmachine.gametest;

import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_recipe_codec")
@PrefixGameTestTemplate(false)
public final class RejectedMachineRecipeReloadGameTests {

    private static final String SYSTEM_FAILURE = "GameTest resource listener failed after machine recipe staging";
    private static boolean failNextReload;

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void failAfterMachineRecipeStaging(AddReloadListenerEvent event) {
        if (failNextReload) {
            failNextReload = false;
            event.addListener((ResourceManagerReloadListener) resources -> {
                throw new IllegalStateException(SYSTEM_FAILURE);
            });
        }
    }

    private RejectedMachineRecipeReloadGameTests() {}

    @GameTest(templateNamespace = "mmcece_recipe_codec", template = "empty16", batch = "rejected_recipe_reload", timeoutTicks = 600)
    public static void rejected_stage_keeps_the_previously_published_recipe_catalog(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var repository = server.getPackRepository();
        var originalPacks = List.copyOf(repository.getSelectedIds());
        var owner = RecipeResourceRegressionGameTests.build(helper, false).owner();
        helper.runAfterDelay(3, () -> {
            try {
                var level = (ServerLevel) owner.structureLevel();
                for (int attempt = 0; attempt < 200; attempt++) {
                    var registration = owner.structureRegistration();
                    if (registration != null && registration.canCommit(level)) {
                        break;
                    }
                    StructureService.advance(level, 512, 64, 50_000_000L);
                }
                helper.assertTrue(
                        owner.structureRegistration() != null && owner.structureRegistration().canCommit(level),
                        "Reload test machine structure did not settle");
                rejectedStageCheck(helper, owner, originalPacks);
            } catch (RuntimeException | AssertionError failure) {
                helper.fail("Rejected reload setup failed: " + failure);
            }
        });
    }

    private static void rejectedStageCheck(GameTestHelper helper, StructureService.StructureSubject owner, List<String> originalPacks) {
        var server = helper.getLevel().getServer();
        var repository = server.getPackRepository();
        var selected = new ArrayList<>(originalPacks);
        var originalManager = server.getRecipeManager();
        var originalCatalog = MachineRecipeService.catalogFor(owner).orElse(null);
        var originalDefinition = StructureService.definition(owner.structureMachineId());
        var originalDefinitionEpoch = StructureService.definitionEpoch();
        var rejectedRecipe = ResourceLocation.parse("mmcece:mmcece/test_rejected_generation");
        failNextReload = true;
        var rejectedReload = server.reloadResources(selected);
        Runnable[] verifyRejectedReload = new Runnable[1];
        verifyRejectedReload[0] = () -> {
            if (!rejectedReload.isDone()) {
                helper.runAfterDelay(1, verifyRejectedReload[0]);
                return;
            }
            Throwable failure = null;
            try {
                rejectedReload.join();
            } catch (RuntimeException rejected) {
                failure = rejected;
            }
            String assertionFailure = null;
            try {
                boolean listenerFailed = false;
                for (var cause = failure; cause != null; cause = cause.getCause()) {
                    listenerFailed |= SYSTEM_FAILURE.equals(cause.getMessage());
                }
                helper.assertTrue(listenerFailed, "Reload did not fail in the resource listener: " + failure);
                var retained = MachineRecipeService.catalogFor(owner).orElse(null);
                helper.assertTrue(
                        retained != null && originalCatalog != null && retained == originalCatalog && retained.isCurrent(),
                        "Rejected generation invalidated the previous catalog: original=" + originalCatalog + ", retained=" + retained + ", retainedCurrent=" + (retained != null && retained.isCurrent()) + ", managerSame=" + (server.getRecipeManager() == originalManager));
                helper.assertTrue(
                        StructureService.definitionEpoch() == originalDefinitionEpoch && StructureService.definition(owner.structureMachineId()) == originalDefinition,
                        "Rejected recipe generation published its staged machine definitions");
                helper.assertTrue(
                        server.getRecipeManager() == originalManager && server.getRecipeManager().byKey(rejectedRecipe).isEmpty() && retained.recipes() == originalCatalog.recipes(),
                        "Rejected generation replaced the live recipe table: retainedIndexSame=" + (retained
                                .recipes() == originalCatalog.recipes()) + ", managerSame=" +
                                (server
                                        .getRecipeManager() == originalManager) +
                                ", rejectedPresent=" + server.getRecipeManager()
                                        .byKey(rejectedRecipe).isPresent());
            } catch (RuntimeException | AssertionError error) {
                assertionFailure = "Rejected reload retention assertion: " + error;
            }
            try {
                failNextReload = false;
                String result = assertionFailure;
                var restoreReload = server.reloadResources(originalPacks);
                Runnable[] verifyRestore = new Runnable[1];
                verifyRestore[0] = () -> {
                    if (!restoreReload.isDone()) {
                        helper.runAfterDelay(1, verifyRestore[0]);
                        return;
                    }
                    Throwable restoreFailure = null;
                    try {
                        restoreReload.join();
                    } catch (RuntimeException restoreRejected) {
                        restoreFailure = restoreRejected;
                    }
                    if (restoreFailure != null) {
                        helper.fail("Cleanup reload after rejected generation failed: " + restoreFailure);
                        return;
                    }
                    if (result != null) {
                        helper.fail(result);
                        return;
                    }
                    helper.succeed();
                };
                helper.runAfterDelay(1, verifyRestore[0]);
            } catch (RuntimeException cleanupFailure) {
                helper.fail("Cleanup after rejected recipe generation failed: " + cleanupFailure);
            }
        };
        helper.runAfterDelay(1, verifyRejectedReload[0]);
    }
}
