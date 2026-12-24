package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.controller.MachineControllerStatusClient;
import com.lw.modularmachine.client.screen.MachineContainerScreen;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

/**
 * Original-style controller panel: found blueprint, found structure, status and
 * recipe progress as a percentage.
 */
public final class MachineControllerScreen extends MachineContainerScreen<MachineControllerMenu> {

    private static final ResourceLocation TEXTURE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/guicontroller_large.png");

    public MachineControllerScreen(MachineControllerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, TEXTURE, 213);
        MachineControllerStatusClient.attach(this);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        GuiPanelDraw.scaled(graphics, ControllerStatusLabels.SCALE, () -> drawStatus(graphics));
    }

    private void drawStatus(GuiGraphics graphics) {
        int x = 12;
        int y = 12;
        var status = menu.status();
        if (status == null) {
            ControllerStatusLabels.drawWaiting(graphics, font, menu, x, y);
            return;
        }
        y = ControllerStatusLabels.drawStatus(
                graphics,
                font,
                menu,
                x,
                y,
                status.structureState(),
                status.machineId(),
                ControllerStatusLabels.state(status));
        if (status.duration() > 0) {
            y = ControllerStatusLabels.drawParagraph(
                    graphics,
                    font,
                    x,
                    y,
                    ControllerStatusLabels.progressLine(status.progress(), status.duration()));
        }
        ControllerStatusLabels
                .drawPerformance(graphics, font, x, y, status.averageTickMicros(), status.averageSearchMicros());
        ControllerClientPublisher.drawGui(
                menu.controller(),
                menu.guiCustomData(),
                graphics,
                font,
                x,
                y + 25,
                ControllerStatusLabels.TEXT_WIDTH,
                (int) (146 / ControllerStatusLabels.SCALE));
    }
}
