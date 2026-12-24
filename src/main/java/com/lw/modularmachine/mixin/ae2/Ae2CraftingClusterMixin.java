package com.lw.modularmachine.mixin.ae2;

import com.lw.modularmachine.integration.ae2.Ae2PatternJobs;

import appeng.me.cluster.implementations.CraftingCPUCluster;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Publishes already captured restore proof when the CPU gains a world owner.
 */
@Pseudo
@Mixin(targets = "appeng.me.cluster.implementations.CraftingCPUCluster", remap = false)
public abstract class Ae2CraftingClusterMixin {

    @Inject(method = "addBlockEntity", at = @At("RETURN"))
    private void MMCECE$associateRestoredPatternOrder(CallbackInfo callback) {
        var cluster = (CraftingCPUCluster) (Object) this;
        Ae2PatternJobs.associated(cluster.craftingLogic, cluster);
    }

    @Inject(method = "done", at = @At("RETURN"))
    private void MMCECE$publishRestoredPatternAvailability(CallbackInfo callback) {
        Ae2PatternJobs.clusterReady((CraftingCPUCluster) (Object) this);
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void MMCECE$invalidatePatternAvailability(CallbackInfo callback) {
        Ae2PatternJobs.clusterUnavailable((CraftingCPUCluster) (Object) this);
    }
}
