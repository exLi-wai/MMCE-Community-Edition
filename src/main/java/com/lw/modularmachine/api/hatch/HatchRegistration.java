package com.lw.modularmachine.api.hatch;

import com.lw.modularmachine.registry.ExternalHatchRegistrationRegistry;

import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Controlled registration facade for add-on-owned ordinary combination hatches. */
public final class HatchRegistration {

    private HatchRegistration() {}

    /**
     * Adds a shared Machine hatch block to the add-on's own block register.
     *
     * <p>
     * Call during mod construction before registry events. The add-on retains
     * responsibility for block items, resources and creative placement.
     * </p>
     */
    public static DeferredBlock<? extends Block> register(DeferredRegister.Blocks blocks, ExternalHatchSpec spec) {
        return ExternalHatchRegistrationRegistry.register(blocks, spec);
    }
}
