package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.PatternCompatibilityProof;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.PatternRecipeChecks;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;

import java.util.List;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class PatternRecipeLockGameTest {

    @GameTest(template = "empty16", timeoutTicks = 160)
    public static void providerPublishesMismatchedPatternsWhileRuntimeRejectsWrongAmounts(GameTestHelper helper) {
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
        factory.threadConfiguration().replaceThreads(List.of());
        helper.runAfterDelay(3, () -> {
            for (int attempt = 0; attempt < 200 && !factory.canCommitStructure(); attempt++) {
                StructureService.advance(level, 512, 64, 50_000_000L);
            }
            helper.assertTrue(factory.canCommitStructure(), "Factory must own the pattern gateway");
            var registries = level.registryAccess();
            var wrongAmountStack = PatternDetailsHelper.encodeProcessingPattern(
                    List.of(new GenericStack(AEItemKey.of(Items.DIRT), 2)),
                    List.of(new GenericStack(AEItemKey.of(Items.IRON_INGOT), 1)));
            provider.patternInventory().setStackInSlot(0, wrongAmountStack);
            var wrongAmount = provider.connection().pattern(wrongAmountStack).orElseThrow();
            helper.assertTrue(
                    availablePatterns(provider).size() == 1,
                    "Structure confirmation must publish patterns without business threads or a recipe search");
            factory.threadConfiguration().replaceThreads(List.of(thread));
            var catalog = MachineRecipeService
                    .catalogForFactory(factory, thread.threadId(), MachineRecipeService.catalogFor(factory).orElseThrow())
                    .orElseThrow();
            var nativeRecipe = catalog.definition(recipe.toString());
            helper.assertTrue(nativeRecipe != null, "The locked native recipe must be available for runtime verification");
            var nativeMismatch = PatternRecipeChecks
                    .prepareMatch(wrongAmount, "", nativeRecipe, UpgradeSnapshot.identity(0), registries);
            try {
                int visits = 0;
                while (nativeMismatch.status() == PatternCompatibilityProof.Status.PENDING) {
                    helper.assertTrue(++visits < 10_000, "The mismatched input proof must finish");
                    nativeMismatch.advance(64);
                }
                helper.assertTrue(
                        nativeMismatch.status() == PatternCompatibilityProof.Status.NO_MATCH,
                        "The production payment proof must still reject the wrong declared input amount");
            } finally {
                nativeMismatch.close();
            }
            helper.assertTrue(
                    availablePatterns(provider).size() == 1,
                    "AE must publish the real processing pattern even though its declared input amount mismatches the recipe");
            helper.startSequence().thenExecute(() -> {
                factory.threadConfiguration().replaceThreads(List.of(thread.withLockedRecipe(recipe.withSuffix("_missing"))));
                helper.assertTrue(
                        availablePatterns(provider).size() == 1,
                        "AE publication must not depend on the configured factory recipe lock resolving");
            }).thenExecute(() -> {
                factory.threadConfiguration().replaceThreads(List.of(thread.withLockedRecipe(null)));
            }).thenExecute(
                    () -> helper.assertTrue(
                            availablePatterns(provider).size() == 1,
                            "Unlock must retain the pattern already published by the provider"))
                    .thenExecute(() -> {
                        var saved = provider.saveWithoutMetadata(registries);
                        provider.connection().onChunkUnloaded();
                        provider.loadWithComponents(saved, registries);
                        provider.connection().onLoad();
                    }).thenWaitUntil(() -> {
                        helper.assertTrue(factory.canCommitStructure(), "Provider restore must revalidate the structure");
                        helper.assertTrue(
                                availablePatterns(provider).size() == 1,
                                "The restored provider must continue publishing its saved pattern");
                    }).thenExecute(() -> {
                        StructureService.unregister(factory);
                        PatternProductionService.invalidate(factory);
                        helper.assertTrue(
                                availablePatterns(provider).isEmpty(),
                                "An ownerless provider must stop publishing patterns");
                    }).thenSucceed();
        });
    }

    private static List<?> availablePatterns(PatternProviderBlockEntity provider) {
        return ((ICraftingProvider) provider.connection()).getAvailablePatterns();
    }

    private PatternRecipeLockGameTest() {}
}
