package com.lw.modularmachine.network;

import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.appearance.MachineVisibilityPayloads;
import com.lw.modularmachine.network.assembly.ProjectionLengthPayloads;
import com.lw.modularmachine.network.assembly.ProjectionPayloads;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;
import com.lw.modularmachine.network.port.GroupInputPayloads;
import com.lw.modularmachine.network.port.NetworkPortPayloads;
import com.lw.modularmachine.network.port.PatternProviderPayloads;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads;
import com.lw.modularmachine.network.smart.SmartInterfacePayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import net.neoforged.bus.api.IEventBus;

/** Common payload listeners, kept in their established registration order. */
public final class MachinePayloadRegistration {
  private MachinePayloadRegistration() {
  }

  public static void registerListeners(IEventBus modEventBus) {
    modEventBus.addListener(ProjectionPayloads::register);
    modEventBus.addListener(ProjectionLengthPayloads::register);
    modEventBus.addListener(MachinePayloads::register);
    modEventBus.addListener(ControllerGuiDataPayloads::register);
    modEventBus.addListener(UpgradeBusPayloads::register);
    modEventBus.addListener(SmartInterfacePayloads::register);
    modEventBus.addListener(MachineJeiPayloads::register);
    modEventBus.addListener(MachineColorPayloads::register);
    modEventBus.addListener(MachineVisibilityPayloads::register);
    modEventBus.addListener(ParallelControllerPayloads::register);
    modEventBus.addListener(GroupInputPayloads::register);
    modEventBus.addListener(NetworkPortPayloads::register);
    modEventBus.addListener(PatternProviderPayloads::register);
    modEventBus.addListener(RangedSelectionExportPayloads::register);
  }
}
