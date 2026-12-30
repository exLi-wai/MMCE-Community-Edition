package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.registry.MachineCapabilities;
import com.lw.modularmachine.registry.MachineRegistries;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import mekanism.api.lasers.ILaserReceptor;
import mekanism.common.capabilities.Capabilities;

/**
 * Mekanism module registration, entered only after the central Mods gate
 * succeeds.
 */
public final class MekanismIntegration {

    private MekanismIntegration() {}

    public static void initialize(IEventBus bus) {
        ChemicalPlatform.install(new MekanismChemicalAdapter());
        bus.addListener(MekanismIntegration::registerCapabilities);
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        MekanismEnergyIntegration.registerCapabilities(event);
        event.registerBlockEntity(Capabilities.HEAT, MachineRegistries.HEAT_ENTITY.get(), (hatch, side) -> hatch);
        event.registerBlockEntity(
                Capabilities.LASER_RECEPTOR,
                MachineRegistries.LASER_INPUT_HATCH.entityType(),
                (hatch, side) -> new ILaserReceptor() {

                    @Override
                    public void receiveLaserEnergy(long energy) {
                        hatch.recipeBuffer().receive(energy, false);
                    }

                    @Override
                    public boolean canLasersDig() {
                        return false;
                    }
                });
        MachineCapabilities.registerHatch(
                event,
                Capabilities.CHEMICAL.block(),
                ResourceType.CHEMICAL,
                resources -> new MekanismHatchHandler(resources.chemicals()),
                channels -> new MekanismHatchHandler(channels.stream().map(ResourceHatchComponent::chemicals).toList()));
    }
}
