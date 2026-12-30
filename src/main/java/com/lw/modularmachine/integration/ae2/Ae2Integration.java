package com.lw.modularmachine.integration.ae2;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.integration.appmek.AppMekanisticsIntegration;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternNetworkPlatform;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import appeng.api.AECapabilities;
import appeng.api.stacks.AEKey;

import java.util.function.Function;

/** AE2 module registration, including its optional AppMek key bridge. */
public final class Ae2Integration {

    private Ae2Integration() {}

    public static void initialize(IEventBus bus) {
        Function<ChemicalStackData, AEKey> chemicals = null;
        Function<AEKey, NetworkHatchResource> chemicalDecoder = null;
        if (Mods.MEKANISM.isLoaded() && Mods.APPMEK.isLoaded()) {
            chemicals = AppMekanisticsIntegration::key;
            chemicalDecoder = AppMekanisticsIntegration::resource;
        }
        MachineNetworkPlatform.install(new Ae2NetworkAdapter(chemicals));
        var patternChemicals = chemicals;
        var patternDecoder = chemicalDecoder;
        PatternNetworkPlatform.install(provider -> new Ae2PatternConnection(provider, patternChemicals, patternDecoder));
        Ae2PatternJobs.initialize();
        bus.addListener(Ae2Integration::registerCapabilities);
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST, MachineRegistries.NETWORK_HATCH_ENTITY.get(), (hatch, context) -> hatch.connection() instanceof Ae2Connection connection ? connection : null);
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST, MachineRegistries.ME_PATTERN_PROVIDER.entityType(), (provider, context) -> provider.connection() instanceof Ae2PatternConnection connection ? connection : null);
    }
}
