package com.lw.modularmachine.integration.astral;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.registry.MachineRegistrar;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.registries.DeferredHolder;

import com.mojang.serialization.MapCodec;
import hellfirepvp.astralsorcery.common.lib.RegistriesAS;
import hellfirepvp.astralsorcery.common.linking.LinkContainer;
import hellfirepvp.astralsorcery.common.starlight.api.provider.TransmissionNodeProvider;
import hellfirepvp.astralsorcery.common.starlight.api.provider.TransmissionSourceNodeProvider;

public final class AstralIntegration {

    private static final MachineRegistrar.RegistryBuilder<TransmissionNodeProvider<?>> NODES = MachineRegistrar.REGISTRATE
            .registry(RegistriesAS.KEY_TRANSMISSION_NODES);

    /** Internal provider shared with the starlight output hatch. */
    public static final DeferredHolder<TransmissionNodeProvider<?>, ? extends TransmissionSourceNodeProvider<StarlightOutputNode>> OUTPUT = NODES
            .entry("starlight_output", OutputProvider::new);

    private AstralIntegration() {}

    public static void initialize() {
        var expected = ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "starlight_output");
        if (!OUTPUT.getId().equals(expected)) {
            throw new IllegalStateException("Unexpected Astral transmission node ID " + OUTPUT.getId());
        }
    }

    static final class OutputProvider implements TransmissionSourceNodeProvider<StarlightOutputNode> {

        @Override
        public StarlightOutputNode provideNewNode(BlockPos position) {
            return new StarlightOutputNode(position, new LinkContainer());
        }

        @Override
        public MapCodec<StarlightOutputNode> nodeCodec() {
            return StarlightOutputNode.CODEC;
        }
    }
}
