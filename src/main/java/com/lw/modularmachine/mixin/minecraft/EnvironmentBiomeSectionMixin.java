package com.lw.modularmachine.mixin.minecraft;

import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentBiomeObservations;

import net.minecraft.world.level.chunk.LevelChunkSection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla biome writes replace the section container in exactly these methods. */
@Mixin(LevelChunkSection.class)
public abstract class EnvironmentBiomeSectionMixin {

    @Inject(method = { "read", "readBiomes", "fillBiomesFromNoise" }, at = @At("RETURN"))
    private void MMCECE$biomesReplaced(CallbackInfo callback) {
        EnvironmentBiomeObservations.changed((LevelChunkSection) (Object) this);
    }
}
