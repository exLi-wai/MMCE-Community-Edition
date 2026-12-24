package com.lw.modularmachine.mixin.ae2;

import com.lw.modularmachine.integration.ae2.Ae2PatternJobs;

import appeng.api.networking.crafting.ICraftingCPU;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A requester can cancel its link before the CPU next runs finishJob. */
@Pseudo
@Mixin(targets = "appeng.crafting.CraftingLink", remap = false)
public abstract class Ae2CraftingLinkMixin {

    @Shadow
    abstract ICraftingCPU getCpu();

    @Inject(method = { "setCanceled", "setDone" }, at = @At("RETURN"))
    private void MMCECE$invalidatePatternOrder(boolean terminal, CallbackInfo callback) {
        if (terminal && getCpu() instanceof CraftingCPUCluster cluster && cluster.craftingLogic.getLastLink() == (Object) this) {
            Ae2PatternJobs.clusterUnavailable(cluster);
        }
    }
}
