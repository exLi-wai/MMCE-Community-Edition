package com.lw.modularmachine.api.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Frame-local drawing only. The graphics origin and mouse are local to bounds, which are window-relative. */
public interface GuiDrawContext {

    GuiGraphics graphics();

    Font font();

    GuiRect bounds();

    int windowWidth();

    int windowHeight();

    int mouseX();

    int mouseY();

    float partialTick();

    GuiStateView state();

    /** Shared by all paint layers in one frame of this window. */
    default long frameId() {
        return 0;
    }

    /** Draw a line at the cursor if the callback area is hovered. */
    default void tooltip(Component line) {}

    /** Publish a window-relative rectangle for this frame only if the callback succeeds. */
    void addExclusion(GuiRect rectangle);
}
