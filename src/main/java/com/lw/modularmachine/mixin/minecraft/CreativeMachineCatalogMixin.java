package com.lw.modularmachine.mixin.minecraft;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;

import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vanilla's creative tab cache normally only checks features, permissions and registries. */
@Mixin(CreativeModeTabs.class)
public abstract class CreativeMachineCatalogMixin {

    @Shadow
    private static CreativeModeTab.ItemDisplayParameters CACHED_PARAMETERS;

    @Unique
    private static long MMCECE$catalogGeneration;

    @Inject(method = "tryRebuildTabContents", at = @At("HEAD"))
    private static void MMCECE$refreshMachineItems(CallbackInfoReturnable<Boolean> callback) {
        long generation = ClientMachineCatalog.generation();
        if (generation != MMCECE$catalogGeneration) {
            MMCECE$catalogGeneration = generation;
            CACHED_PARAMETERS = null;
        }
    }
}
