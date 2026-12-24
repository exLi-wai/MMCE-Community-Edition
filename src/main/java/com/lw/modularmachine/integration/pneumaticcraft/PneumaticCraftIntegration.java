package com.lw.modularmachine.integration.pneumaticcraft;

import com.lw.modularmachine.registry.MachineRegistries;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import me.desht.pneumaticcraft.api.PNCCapabilities;

public final class PneumaticCraftIntegration {

    private PneumaticCraftIntegration() {}

    public static void initialize(IEventBus bus) {
        bus.addListener(PneumaticCraftIntegration::registerCapabilities);
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(PNCCapabilities.AIR_HANDLER_MACHINE, MachineRegistries.COMPRESSED_AIR_ENTITY.get(), (hatch, side) -> hatch.handler());
    }
}
