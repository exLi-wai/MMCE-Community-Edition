package com.lw.modularmachine.client.network;

import com.lw.modularmachine.client.appearance.MachineColorHandlers;
import com.lw.modularmachine.client.appearance.MachineVisibilityClient;
import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.controller.MachineControllerStatusClient;
import com.lw.modularmachine.client.screen.network.NetworkPortScreen;
import com.lw.modularmachine.client.screen.network.PatternProviderScreen;
import com.lw.modularmachine.client.preview.render.WorldProjection;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.selection.RangedSelectionExportClient;
import com.lw.modularmachine.integration.kubejs.client.KubeJSControllerClientBridge;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.port.GroupInputMenu;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.smart.SmartInterfaceMenu;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.port.GroupInputPayloads;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.appearance.MachineVisibilityPayloads;
import com.lw.modularmachine.network.port.NetworkPortPayloads;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;
import com.lw.modularmachine.network.port.PatternProviderPayloads;
import com.lw.modularmachine.network.assembly.ProjectionPayloads;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads;
import com.lw.modularmachine.network.smart.SmartInterfacePayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import net.minecraft.client.Minecraft;

/**
 * Client packet delivery bindings; each callback retains its original menu or
 * screen checks.
 */
public final class ClientPayloadReceivers {
  private ClientPayloadReceivers() {
  }

  public static void registerStatusReceivers() {
    MachinePayloads.setResourceClientReceiver(MachineControllerStatusClient::receiveResource);
    MachinePayloads.setFactoryClientReceiver(MachineControllerStatusClient::receiveFactory);
    MachinePayloads.setFactoryResultReceiver(payload -> {
      var player = Minecraft.getInstance().player;
      if (player != null && player.containerMenu instanceof FactoryControllerMenu menu) {
        menu.acceptResult(payload);
      }
    });
    registerComponentReceivers();
  }

  private static void registerComponentReceivers() {
    MachineColorPayloads.setClientReceiver(MachineColorHandlers::receive);
    MachineVisibilityPayloads.setClientReceiver(MachineVisibilityClient::receive);
    MachinePayloads.setClientReceiver(MachineControllerStatusClient::receive);
    NetworkPortPayloads.setClientReceiver(NetworkPortScreen::receive);
    PatternProviderPayloads.setClientReceiver(PatternProviderScreen::receive);
    RangedSelectionExportPayloads.setReceiver(RangedSelectionExportClient::receive);
    KubeJSControllerClientBridge.setInstaller(ControllerClientPublisher::install);
    UpgradeBusPayloads.setClientReceiver(MachineControllerStatusClient::receiveUpgradeBus);
    ParallelControllerPayloads.setClientReceiver(payload -> {
      var player = Minecraft.getInstance().player;
      if (player != null && player.containerMenu instanceof ParallelControllerMenu menu) {
        menu.acceptStatus(payload);
      }
    });
    GroupInputPayloads.setClientReceiver(payload -> {
      var player = Minecraft.getInstance().player;
      if (player != null && player.containerMenu instanceof GroupInputMenu menu) {
        menu.acceptStatus(payload);
      }
    });
    SmartInterfacePayloads.setClientReceiver(payload -> {
      var player = Minecraft.getInstance().player;
      if (player != null && player.containerMenu instanceof SmartInterfaceMenu menu) {
        menu.acceptStatus(payload);
      }
    });
    ControllerGuiDataPayloads.setClientReceiver(update -> {
      var player = Minecraft.getInstance().player;
      if (player == null) {
        return;
      }
      if (player.containerMenu instanceof MachineControllerMenu menu) {
        menu.acceptGuiData(update);
      } else if (player.containerMenu instanceof FactoryControllerMenu menu) {
        menu.acceptGuiData(update);
      }
    });
  }

  public static void registerCatalogReceivers() {
    MachineJeiPayloads.setReceiver(ClientMachineCatalog::receive);
    ProjectionPayloads.setReceiver(WorldProjection::receive);
  }
}
