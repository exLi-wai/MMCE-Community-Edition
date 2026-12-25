package com.lw.modularmachine.api.port;

import com.lw.modularmachine.registry.ExternalPortRegistrationRegistry;

import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Controlled registration facade for add-on-owned ordinary combination ports. */
public final class PortRegistration {

    private PortRegistration() {}

    /**
     * Adds a shared Machine port block to the add-on's own block register.
     *
     * <p>
     * Call during mod construction before registry events. The add-on retains
     * responsibility for block items, resources and creative placement.
     * </p>
     */
    public static DeferredBlock<? extends Block> register(DeferredRegister.Blocks blocks, ExternalPortSpec spec) {
        return ExternalPortRegistrationRegistry.register(blocks, spec);
    }
}
