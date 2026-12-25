package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.api.client.controller.ControllerClientEvents;
import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.controller.MachineControllerStatusClient;
import com.lw.modularmachine.client.ui.ControllerUiAssembler;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.Map;
import java.util.Set;

/**
 * Original-style controller panel: found blueprint, found structure, status and
 * recipe progress as a percentage.
 */
public final class MachineControllerScreen extends ControllerScreen<MachineControllerMenu> {

    public MachineControllerScreen(MachineControllerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, ControllerUiAssembler.Layout.MACHINE, Set.of("status"));
        MachineControllerStatusClient.attach(this);
    }

    @Override
    UiBindingValue binding(String key) {
        return ControllerUiBindings.machine(menu.status(), key);
    }

    @Override
    ControllerClientEvents.GuiEvent guiEvent() {
        return ControllerClientPublisher.guiEvent(menu.controller(), menu.guiCustomData());
    }

    @Override
    void mount(ControllerUiAssembler ui, Map<String, Action> actions) {
        mountStatus(ui, new UiBounds(8, 8, 135, 120), this::drawStatus);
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
        drawInfo(graphics, x, y, 146);
    }
}
