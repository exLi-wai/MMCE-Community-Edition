package com.lw.modularmachine.registry;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.machine.component.PortCapabilities;
import com.lw.modularmachine.machine.component.ResourcePortComponent;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;

import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import java.util.List;
import java.util.function.Function;

public final class MachineCapabilities {

    private MachineCapabilities() {}

    public static void register(RegisterCapabilitiesEvent event) {
        registerPort(event, Capabilities.ItemHandler.BLOCK, PortCapabilities::items);
        registerPort(event, Capabilities.FluidHandler.BLOCK, PortCapabilities::fluids);
        registerPort(event, Capabilities.EnergyStorage.BLOCK, PortCapabilities::energy);
    }

    private static <T, C> void registerPort(RegisterCapabilitiesEvent event, BlockCapability<T, C> capability, Function<MachinePortBlockEntity, T> view) {
        event.registerBlockEntity(capability, MachineRegistries.PORT_ENTITY.get(), (port, side) -> view.apply(port));
    }

    public static <T, C> void registerEnergy(RegisterCapabilitiesEvent event, BlockCapability<T, C> capability, Function<ExternalEnergyStorage, T> adapter) {
        registerPort(event, capability, ResourceType.ENERGY, channel -> adapter.apply(channel.energy()), channels -> adapter.apply(new PortCapabilities.Energy(channels)));
    }

    /**
     * Only ordinary ports expose these capabilities. Optional adapters supply their
     * protocol view.
     */
    public static <T, C> void registerPort(RegisterCapabilitiesEvent event, BlockCapability<T, C> capability, ResourceType resource, Function<ResourcePortComponent, T> view, Function<List<ResourcePortComponent>, T> combined) {
        registerPort(event, capability, port -> PortCapabilities.resolve(port, resource, view, combined));
    }
}
