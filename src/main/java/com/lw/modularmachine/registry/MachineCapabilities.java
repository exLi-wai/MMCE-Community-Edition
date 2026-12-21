package com.lw.modularmachine.registry;

import com.lw.modularmachine.api.component.ResourceType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

public final class MachineCapabilities {
  private MachineCapabilities() {
  }

  public static void register(RegisterCapabilitiesEvent event) {
    event.registerBlockEntity(
        Capabilities.ItemHandler.BLOCK,
        MachineRegistries.PORT_ENTITY.get(),
        (port, side) -> port.resources().schemaSupported()
            && port.resources().kind().resource() == ResourceType.ITEM ? port.resources().itemCapability() : null);

    event.registerBlockEntity(
        Capabilities.FluidHandler.BLOCK,
        MachineRegistries.PORT_ENTITY.get(),
        (port, side) -> port.resources().schemaSupported()
            && port.resources().kind().resource() == ResourceType.FLUID ? port.resources().fluidCapability() : null);

    event.registerBlockEntity(
        Capabilities.EnergyStorage.BLOCK,
        MachineRegistries.PORT_ENTITY.get(),
        (port, side) -> port.resources().schemaSupported()
            && port.resources().kind().resource() == ResourceType.ENERGY ? port.resources().energyCapability() : null);
  }
}
