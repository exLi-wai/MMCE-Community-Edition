package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.resource.ContextAwareReloadListener;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Stage typed declarations against the same tag snapshot used by adapters. */
public final class MachineRecipeReloadListener extends ContextAwareReloadListener {

    private static final Logger LOGGER = LogUtils.getLogger();
    private final RecipeManager target;

    MachineRecipeReloadListener(RecipeManager target) {
        this.target = target;
    }

    @Override
    public CompletableFuture<Void> reload(PreparableReloadListener.PreparationBarrier barrier, ResourceManager resources, ProfilerFiller prepareProfiler, ProfilerFiller applyProfiler, Executor background, Executor game) {
        return barrier.wait(null).thenAcceptAsync(ignoredBarrier -> {
            var itemTags = new LinkedHashMap<ResourceLocation, List<Item>>();
            getContext().getAllTags(Registries.ITEM)
                    .forEach((id, holders) -> itemTags.put(id, holders.stream().map(holder -> holder.value()).toList()));
            MachineRecipeService
                    .stage(target, RecipeScriptSources.snapshot(target), getRegistryLookup(), new RecipeAdapterTags(itemTags));
        }, game).whenCompleteAsync((ignored, failure) -> {
            if (failure != null) {
                StructureService.discardStagedDefinitions(target);
                try {
                    MachineRecipeService.retainPublishedAfterRejection(target);
                } catch (RuntimeException recoveryFailure) {
                    LOGGER.error("Failed to retain the last published machine recipe generation", recoveryFailure);
                }
            }
            RecipeScriptSources.clear(target);
        }, game);
    }
}
