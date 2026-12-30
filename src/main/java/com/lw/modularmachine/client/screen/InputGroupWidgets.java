package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.menu.hatch.GroupInputMenu;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Internal shared side-tab entry without changing legacy inventory or tank
 * geometry.
 */
public final class InputGroupWidgets {

    private InputGroupWidgets() {}

    public static Button entry(int containerId, int left, int top) {
        return entry(() -> {
            var minecraft = Minecraft.getInstance();
            if (minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(containerId, GroupInputMenu.OPEN_BUTTON);
            }
        }, left, top);
    }

    public static Button entry(Runnable open, int left, int top) {
        return Button.builder(Component.translatable("menu.mmcece.group.open"), button -> open.run())
                .bounds(left, top, 40, 20).build();
    }
}
