package com.lw.modularmachine.client.network;

import com.lw.modularmachine.client.appearance.MachineColorHandlers;
import com.lw.modularmachine.client.appearance.MachineVisibilityClient;
import com.lw.modularmachine.client.controller.MachineControllerStatusClient;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.render.WorldProjection;
import com.lw.modularmachine.client.screen.network.NetworkHatchScreen;
import com.lw.modularmachine.client.screen.network.PatternProviderScreen;
import com.lw.modularmachine.client.selection.RangedSelectionExportClient;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.appearance.MachineVisibilityPayloads;
import com.lw.modularmachine.network.assembly.ProjectionPayloads;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.network.hatch.PatternProviderPayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;

import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Client packet delivery bindings; each callback retains its original menu or screen checks. */
public final class ClientPayloadReceivers {

    private ClientPayloadReceivers() {}

    public static void registerStatusReceivers() {
        MachineNetwork.bindClient(MachinePayloads.RESOURCE_STATUS_TYPE, MachineControllerStatusClient::receiveResource);
        MachineNetwork.bindClient(MachinePayloads.FACTORY_RESULT_TYPE, toMenu(FactoryControllerMenu.class, FactoryControllerMenu::acceptResult));
        MachineNetwork.bindClient(MachinePayloads.STATUS_TYPE, MachineControllerStatusClient::receive);
        MachineNetwork.bindClient(MachinePayloads.FACTORY_STATUS_TYPE, MachineControllerStatusClient::receiveFactory);
        registerComponentReceivers();
    }

    private static void registerComponentReceivers() {
        MachineNetwork.bindClient(MachineColorPayloads.TYPE, MachineColorHandlers::receive);
        MachineNetwork.bindClient(MachineVisibilityPayloads.TYPE, MachineVisibilityClient::receive);
        MachineNetwork.bindClient(NetworkHatchPayloads.STATUS, NetworkHatchScreen::receive);
        MachineNetwork.bindClient(PatternProviderPayloads.STATUS, PatternProviderScreen::receive);
        MachineNetwork.bindClient(RangedSelectionExportPayloads.REPLY, RangedSelectionExportClient::receive);
        MachineNetwork.bindClient(UpgradeBusPayloads.TYPE, MachineControllerStatusClient::receiveUpgradeBus);
        MachineNetwork.bindClient(ParallelControllerPayloads.STATUS, toMenu(ParallelControllerMenu.class, ParallelControllerMenu::acceptStatus));
        MachineNetwork.bindClient(GroupInputPayloads.STATUS, toMenu(GroupInputMenu.class, GroupInputMenu::acceptStatus));
        MachineNetwork.bindClient(ControllerGuiDataPayloads.TYPE, ClientPayloadReceivers::receiveControllerGuiData);
    }

    private static <M extends AbstractContainerMenu, P> Consumer<P> toMenu(
                                                                           Class<M> menuType, BiConsumer<M, P> receiver) {
        return payload -> {
            var player = Minecraft.getInstance().player;
            if (player != null && menuType.isInstance(player.containerMenu)) {
                receiver.accept(menuType.cast(player.containerMenu), payload);
            }
        };
    }

    public static void registerCatalogReceivers() {
        MachineNetwork.bindClient(MachineJeiPayloads.TYPE, ClientMachineCatalog::receive);
        MachineNetwork.bindClient(ProjectionPayloads.TYPE, WorldProjection::receive);
    }

    private static void receiveControllerGuiData(ControllerGuiDataPayloads.Update update) {
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        if (player.containerMenu instanceof MachineControllerMenu menu) {
            menu.acceptGuiData(update);
        } else if (player.containerMenu instanceof FactoryControllerMenu menu) {
            menu.acceptGuiData(update);
        }
    }
}
