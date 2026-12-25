package com.lw.modularmachine.client.controller;

import com.lw.modularmachine.client.screen.controller.MachineControllerScreen;
import com.lw.modularmachine.client.screen.hatch.MachineResourceScreen;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPages;

import net.minecraft.client.Minecraft;

public final class MachineControllerStatusClient {

    private static MachinePayloads.ControllerStatusPayload pendingController;
    private static MachinePayloads.ResourceHatchStatusPayload pendingResource;

    private MachineControllerStatusClient() {}

    public static void receive(MachinePayloads.ControllerStatusPayload payload) {
        pendingController = payload;
        var screen = Minecraft.getInstance().screen;
        if (screen instanceof MachineControllerScreen controllerScreen) {
            controllerScreen.getMenu().acceptStatus(payload);
            pendingController = null;
        }
    }

    public static void receiveResource(MachinePayloads.ResourceHatchStatusPayload payload) {
        pendingResource = payload;
        var screen = Minecraft.getInstance().screen;
        if (screen instanceof MachineResourceScreen resourceScreen) {
            resourceScreen.getMenu().acceptStatus(payload);
            pendingResource = null;
        }
    }

    public static void receiveFactory(MachinePayloads.FactoryStatusPage page) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof FactoryControllerMenu menu) {
            menu.acceptPage(page);
        }
    }

    public static void receiveUpgradeBus(UpgradeBusPages.Page payload) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof UpgradeBusMenu menu) {
            menu.acceptPage(payload);
        }
    }

    public static void attach(MachineControllerScreen screen) {
        if (pendingController != null && pendingController.position().equals(screen.getMenu().controller().getBlockPos())) {
            screen.getMenu().acceptStatus(pendingController);
            pendingController = null;
        }
    }

    public static void attach(MachineResourceScreen screen) {
        if (pendingResource != null && pendingResource.position().equals(screen.getMenu().hatch().getBlockPos())) {
            screen.getMenu().acceptStatus(pendingResource);
            pendingResource = null;
        }
    }
}
