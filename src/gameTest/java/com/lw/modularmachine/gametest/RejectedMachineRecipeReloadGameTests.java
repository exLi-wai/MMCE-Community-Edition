package com.lw.modularmachine.gametest;

import com.google.gson.JsonParser;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.structure.StructureService;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.apache.commons.io.FileUtils;
import net.minecraft.server.level.ServerLevel;

@GameTestHolder("mmcece_recipe_codec")
@PrefixGameTestTemplate(false)
public final class RejectedMachineRecipeReloadGameTests {
  private RejectedMachineRecipeReloadGameTests() {
  }

  @GameTest(templateNamespace = "mmcece_recipe_codec", template = "empty16", batch = "rejected_recipe_reload", timeoutTicks = 600)
  public static void rejected_stage_keeps_the_previously_published_recipe_catalog(GameTestHelper helper)
      throws IOException {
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
      } catch (IOException | RuntimeException | AssertionError failure) {
        helper.fail("Rejected reload setup failed: " + failure);
      }
    });
  }

  private static void rejectedStageCheck(GameTestHelper helper, StructureService.StructureSubject owner, List<String> originalPacks) throws IOException {
    var server = helper.getLevel().getServer();
    var repository = server.getPackRepository();
    var selected = new ArrayList<>(originalPacks);
    var originalManager = server.getRecipeManager();
    var originalCatalog = MachineRecipeService.catalogFor(owner).orElse(null);
    var originalDefinition = StructureService.definition(owner.structureMachineId());
    var originalDefinitionEpoch = StructureService.definitionEpoch();
    var rejectedRecipe = ResourceLocation.parse("mmcece:test_rejected_generation");
    var pack = Files.createTempDirectory(server.getWorldPath(LevelResource.DATAPACK_DIR), "mmcece-recipe-rejected-");
    int format = SharedConstants.getCurrentVersion().getPackVersion(PackType.SERVER_DATA);
    Files.writeString(
        pack.resolve("pack.mcmeta"),
        "{\"pack\":{\"pack_format\":" + format + ",\"description\":\"MMCE rejected recipe generation test\"}}");
    var directory = Files.createDirectories(pack.resolve("data/mmcece/recipe/mmcece"));
    var recipe = JsonParser.parseString(
        "{\"type\":\"mmcece:machine\",\"machine\":\"mmcece:missing_machine_for_rejected_reload\","
            + "\"priority\":7,\"duration\":40,\"inputs\":[{\"stack\":{\"id\":\"minecraft:dirt\"},\"amount\":2}],"
            + "\"outputs\":[{\"stack\":{\"id\":\"minecraft:iron_ingot\"},\"amount\":3}]}");
    Files.writeString(directory.resolve("test_rejected_generation.json"), recipe.toString());
    repository.reload();
    selected.add("file/" + pack.getFileName());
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
        boolean rejectedUnknownMachine = false;
        for (var cause = failure; cause != null; cause = cause.getCause()) {
          rejectedUnknownMachine |= cause.getMessage() != null
              && cause.getMessage().contains("Unknown machine mmcece:missing_machine_for_rejected_reload");
        }
        helper.assertTrue(rejectedUnknownMachine, "Reload did not reject the invalid recipe during staging: " + failure);
        var retained = MachineRecipeService.catalogFor(owner).orElse(null);
        helper.assertTrue(
            retained != null && originalCatalog != null && retained == originalCatalog && retained.isCurrent(),
            "Rejected generation invalidated the previous catalog: original=" + originalCatalog
                + ", retained=" + retained + ", retainedCurrent=" + (retained != null && retained.isCurrent())
                + ", managerSame=" + (server.getRecipeManager() == originalManager));
        helper.assertTrue(
            StructureService.definitionEpoch() == originalDefinitionEpoch
                && StructureService.definition(owner.structureMachineId()) == originalDefinition,
            "Rejected recipe generation published its staged machine definitions");
        helper.assertTrue(
            server.getRecipeManager() == originalManager
                && server.getRecipeManager().byKey(rejectedRecipe).isEmpty()
                && retained.recipes() == originalCatalog.recipes(),
            "Rejected generation replaced the live recipe table: retainedIndexSame="
                + (retained.recipes() == originalCatalog.recipes())
                + ", managerSame=" + (server.getRecipeManager() == originalManager)
                + ", rejectedPresent=" + server.getRecipeManager().byKey(rejectedRecipe).isPresent());
      } catch (RuntimeException | AssertionError error) {
        assertionFailure = "Rejected reload retention assertion: " + error;
      }
      try {
        FileUtils.deleteDirectory(pack.toFile());
        repository.reload();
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
      } catch (IOException | RuntimeException cleanupFailure) {
        helper.fail("Cleanup after rejected recipe generation failed: " + cleanupFailure);
      }
    };
    helper.runAfterDelay(1, verifyRejectedReload[0]);
  }
}
