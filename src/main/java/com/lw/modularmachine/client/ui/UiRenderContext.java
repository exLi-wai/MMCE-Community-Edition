package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import com.mojang.blaze3d.systems.RenderSystem;

import java.util.List;

/** One element, local pose and mouse coordinates. The inherited scissor remains in screen space. */
public record UiRenderContext(UiRoot root, GuiGraphics graphics, GuiPanelDraw panel, Font font, UiBounds bounds,
                              int mouseX, int mouseY, long tick, float partialTick, UiBindingSource bindings, UiRoot.Actions actions) {

    public UiRenderContext(GuiGraphics graphics, GuiPanelDraw panel, Font font, UiBounds bounds, int mouseX, int mouseY, long tick,
                           float partialTick, UiBindingSource bindings, UiRoot.Actions actions) {
        this(null, graphics, panel, font, bounds, mouseX, mouseY, tick, partialTick, bindings, actions);
    }

    public boolean hovered() {
        return mouseX >= 0 && mouseY >= 0 && mouseX < bounds.width() && mouseY < bounds.height();
    }

    public void clipped(UiBounds local, Runnable draw) {
        panel.clipped(local.rectangle(), draw);
    }

    public void tooltip(List<Component> lines) {
        if (!hovered() || lines.isEmpty()) {
            return;
        }
        if (root != null) {
            root.requestTooltip(lines);
        } else {
            GuiPanelDraw.at(graphics, -bounds.x(), -bounds.y(), 0, graphics.guiWidth(), graphics.guiHeight(),
                    ignored -> graphics.renderComponentTooltip(font, lines, mouseX + bounds.x(), mouseY + bounds.y()));
        }
    }

    static void draw(UiRoot root, UiRoot.Placement placement, GuiGraphics graphics, Font font, int x, int y, long tick, float partialTick,
                     UiBindingSource bindings, UiRoot.Actions actions) {
        var area = placement.bounds();
        boolean insideClip = placement.clip() == null || placement.clip().contains(x, y);
        Runnable paint = () -> GuiPanelDraw.at(graphics, area.x(), area.y(), 0, area.width(), area.height(), panel -> {
            float[] color = RenderSystem.getShaderColor();
            float r = color[0], g = color[1], b = color[2], a = color[3];
            try {
                int mouseX = -1;
                int mouseY = -1;
                if (insideClip) {
                    mouseX = x - area.x();
                    mouseY = y - area.y();
                }
                placement.element().draw(new UiRenderContext(root, graphics, panel, font, area,
                        mouseX, mouseY, tick, partialTick, bindings, actions));
            } finally {
                if (r != color[0] || g != color[1] || b != color[2] || a != color[3]) {
                    graphics.setColor(r, g, b, a);
                }
            }
        });
        if (placement.clip() == null) {
            paint.run();
        } else {
            GuiPanelDraw.clipped(graphics, placement.clip().rectangle(), paint);
        }
    }
}
