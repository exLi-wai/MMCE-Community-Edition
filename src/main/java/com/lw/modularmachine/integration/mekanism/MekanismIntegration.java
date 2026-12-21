package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.registry.MachineRegistries;
import mekanism.common.capabilities.Capabilities;
import mekanism.api.lasers.ILaserReceptor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/**
 * Mekanism module registration, entered only after the central Mods gate
 * succeeds.
 */
public final class MekanismIntegration {
  private MekanismIntegration() {
  }

  public static void initialize(IEventBus bus) {
    ChemicalPlatform.install(new MekanismChemicalAdapter());
    bus.addListener(MekanismIntegration::registerCapabilities);
  }

  private static void registerCapabilities(RegisterCapabilitiesEvent event) {
    MekanismEnergyIntegration.registerCapabilities(event);
    event.registerBlockEntity(Capabilities.HEAT, MachineRegistries.HEAT_ENTITY.get(), (hatch, side) -> hatch);
    event.registerBlockEntity(
        Capabilities.LASER_RECEPTOR,
        MachineRegistries.LASER_INPUT_ENTITY.get(),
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
    event.registerBlockEntity(
        Capabilities.CHEMICAL.block(),
        MachineRegistries.PORT_ENTITY.get(),
        (port, side) -> port.resources().schemaSupported()
            && port.resources().kind().resource() == ResourceType.CHEMICAL ? new MekanismPortHandler(port) : null);
  }
}
