package com.lw.modularmachine.registry;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchCapabilities;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;

import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import java.util.List;
import java.util.function.Function;

public final class MachineCapabilities {

    private MachineCapabilities() {}

    public static void register(RegisterCapabilitiesEvent event) {
        registerHatch(event, Capabilities.ItemHandler.BLOCK, HatchCapabilities::items);
        registerHatch(event, Capabilities.FluidHandler.BLOCK, HatchCapabilities::fluids);
        registerHatch(event, Capabilities.EnergyStorage.BLOCK, HatchCapabilities::energy);
    }

    private static <T, C> void registerHatch(RegisterCapabilitiesEvent event, BlockCapability<T, C> capability, Function<MachineHatchBlockEntity, T> view) {
        event.registerBlockEntity(capability, MachineRegistries.HATCH_ENTITY.get(), (hatch, side) -> view.apply(hatch));
    }

    public static <T, C> void registerEnergy(RegisterCapabilitiesEvent event, BlockCapability<T, C> capability, Function<ExternalEnergyStorage, T> adapter) {
        registerHatch(event, capability, ResourceType.ENERGY, channel -> adapter.apply(channel.energy()), channels -> adapter.apply(new HatchCapabilities.Energy(channels)));
    }

    /**
     * Only ordinary hatches expose these capabilities. Optional adapters supply their
     * protocol view.
     */
    public static <T, C> void registerHatch(RegisterCapabilitiesEvent event, BlockCapability<T, C> capability, ResourceType resource, Function<ResourceHatchComponent, T> view, Function<List<ResourceHatchComponent>, T> combined) {
        registerHatch(event, capability, hatch -> HatchCapabilities.resolve(hatch, resource, view, combined));
    }
}
