package com.lw.modularmachine.registry;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.ResourcePortComponent;

import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import java.util.function.Function;

public final class MachineCapabilities {

    private MachineCapabilities() {}

    public static void register(RegisterCapabilitiesEvent event) {
        registerPort(event, Capabilities.ItemHandler.BLOCK, ResourceType.ITEM, ResourcePortComponent::itemCapability);
        registerPort(event, Capabilities.FluidHandler.BLOCK, ResourceType.FLUID, ResourcePortComponent::fluids);
        registerPort(event, Capabilities.EnergyStorage.BLOCK, ResourceType.ENERGY, ResourcePortComponent::energyStorage);
    }

    /**
     * Only ordinary ports expose these capabilities. Optional adapters supply their
     * protocol view.
     */
    public static <T, C> void registerPort(RegisterCapabilitiesEvent event, BlockCapability<T, C> capability, ResourceType resource, Function<ResourcePortComponent, T> view) {
        event.registerBlockEntity(capability, MachineRegistries.PORT_ENTITY.get(), (port, side) -> {
            var resources = port.resources();
            return resources.schemaSupported() && resources.kind().resource() == resource ? view.apply(resources) : null;
        });
    }
}
