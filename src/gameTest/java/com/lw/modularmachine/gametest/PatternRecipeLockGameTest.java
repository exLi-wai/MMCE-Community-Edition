package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.PatternProviderBlockEntity;
import com.lw.modularmachine.machine.factory.FactoryThreadState;
import com.lw.modularmachine.machine.network.NetworkPortResource;
import com.lw.modularmachine.machine.network.pattern.PatternDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.PatternProductionService;
import com.lw.modularmachine.machine.recipe.PatternCompatibilityProof;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.Set;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class PatternRecipeLockGameTest {
  @GameTest(template = "empty16", timeoutTicks = 160)
  public static void provider_rechecks_factory_recipe_lock_and_pattern_amounts(GameTestHelper helper) {
    if (!Mods.AE2.isLoaded()) {
      helper.succeed();
      return;
    }
    var level = helper.getLevel();
    var pos = helper.absolutePos(new BlockPos(7, 5, 7));
    level.setBlockAndUpdate(pos, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
    level.setBlockAndUpdate(pos.offset(-1, 0, 1), MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
    level.setBlockAndUpdate(pos.offset(1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
    var factory = (FactoryControllerBlockEntity) level.getBlockEntity(pos);
    var provider = (PatternProviderBlockEntity) level.getBlockEntity(pos.offset(-1, 0, 1));
    var machine = ResourceLocation.fromNamespaceAndPath("mmcece", "test_pattern_color");
    var recipe = ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/test_pattern_lock");
    factory.bindMachine(machine);
    var thread = new FactoryThreadState(
        "pattern",
        machine,
        recipe,
        true,
        0,
        1,
        0,
        FactoryThreadState.State.IDLE,
        FactoryThreadState.Reason.NONE,
        0,
        UpgradeSnapshot.identity(0));
    factory.threadConfiguration().replaceThreads(List.of(thread));
    helper.runAfterDelay(3, () -> {
      for (int attempt = 0; attempt < 200 && !factory.canCommitStructure(); attempt++) {
        StructureService.advance(level, 512, 64, 50_000_000L);
      }
      helper.assertTrue(factory.canCommitStructure(), "Factory must own the pattern gateway");
      var catalog = MachineRecipeService
          .catalogForFactory(factory, thread.threadId(), MachineRecipeService.catalogFor(factory).orElseThrow())
          .orElseThrow();
      var registries = level.registryAccess();
      var definition = PatternDefinition.capture(new ItemStack(Items.PAPER), registries);
      var input = PatternResourceKey.capture(new NetworkPortResource.Item(new ItemStack(Items.DIRT)), registries);
      var output = PatternResourceKey
          .capture(new NetworkPortResource.Item(new ItemStack(Items.IRON_INGOT)), registries);
      var valid = new PatternRecipeDefinition(definition, Map.of(input, 1L), Map.of(output, 1L));
      var wrongAmount = new PatternRecipeDefinition(definition, Map.of(input, 2L), Map.of(output, 1L));
      PatternProductionService.observe(factory, catalog, thread.threadId());
      helper.assertTrue(PatternProductionService.compatibilityStatus(provider, valid) == PatternCompatibilityProof.Status.PENDING,
          "An empty provider queues declaration proof before accepting any delivery");
      helper.startSequence()
          .thenWaitUntil(() -> helper.assertTrue(PatternProductionService.isCompatible(provider, valid),
              "The shared network queue must finish the locked declaration without inventory"))
          .thenExecute(() -> helper.assertTrue(hasTrackedProof(provider),
              "A completed promise remains attached to the provider lifecycle"))
          .thenWaitUntil(() -> helper.assertTrue(
              PatternProductionService.compatibilityStatus(provider, wrongAmount) != PatternCompatibilityProof.Status.PENDING,
              "The wrong-amount declaration is still being checked"))
          .thenExecute(() -> {
            helper.assertTrue(!PatternProductionService.isCompatible(provider, wrongAmount), "Lock bypassed input amount");
            factory.threadConfiguration().replaceThreads(List.of(thread.withLockedRecipe(recipe.withSuffix("_missing"))));
            PatternProductionService.observe(factory, catalog, thread.threadId());
          })
          .thenWaitUntil(() -> helper.assertTrue(
              PatternProductionService.compatibilityStatus(provider, valid) != PatternCompatibilityProof.Status.PENDING,
              "The changed lock declaration is still pending"))
          .thenExecute(() -> {
            helper.assertTrue(!PatternProductionService.isCompatible(provider, valid), "Missing lock fell back to all recipes");
            factory.threadConfiguration().replaceThreads(List.of(thread.withLockedRecipe(null)));
            PatternProductionService.observe(factory, catalog, thread.threadId());
          })
          .thenWaitUntil(() -> helper.assertTrue(PatternProductionService.isCompatible(provider, valid),
              "Unlock should republish the native recipe without a delivery or search"))
          .thenExecute(() -> {
            var saved = provider.saveWithoutMetadata(registries);
            provider.connection().onChunkUnloaded();
            provider.loadWithComponents(saved, registries);
            provider.connection().onLoad();
            helper.assertTrue(!hasTrackedProof(provider),
                "Same-entity provider restore closes every cached export proof immediately");
          })
          .thenWaitUntil(() -> {
            helper.assertTrue(factory.canCommitStructure(), "Provider restore must revalidate the structure");
            PatternProductionService.observe(factory, catalog, thread.threadId());
            helper.assertTrue(PatternProductionService.isCompatible(provider, valid),
                "The restored empty provider must receive a new current declaration proof");
          })
          .thenExecute(() -> {
            PatternProductionService.invalidate(factory);
            helper.assertTrue(!hasTrackedProof(provider), "Owner end closes completed export proofs");
            helper.assertTrue(PatternProductionService.compatibilityStatus(provider, valid) == PatternCompatibilityProof.Status.NO_MATCH,
                "Ending the owner session revokes its remembered export promise");
          })
          .thenSucceed();
    });
  }

  private static boolean hasTrackedProof(PatternProviderBlockEntity provider) {
    try {
      var field = PatternProductionService.class.getDeclaredField("PROVIDER_PROOFS");
      field.setAccessible(true);
      var proofs = (Map<?, ?>) field.get(null);
      return proofs.get(provider) instanceof Set<?> tracked && !tracked.isEmpty();
    } catch (ReflectiveOperationException failure) {
      throw new IllegalStateException("Cannot inspect export lifecycle ownership", failure);
    }
  }

  private PatternRecipeLockGameTest() {
  }
}
