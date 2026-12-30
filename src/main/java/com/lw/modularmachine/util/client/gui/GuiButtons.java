package com.lw.modularmachine.util.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Buttons drawn directly by a panel. The host supplies its current origin and
 * routes visible left clicks.
 */
public final class GuiButtons {

    public enum Style {

        EDITOR,
        PREVIEW,
        DESIGN,
        TOOL,
        PAGE_ARROW,
        DETAILS;

        public void draw(GuiGraphics graphics, Font font, int x, int y, int width, int height, Component label, boolean enabled, boolean hovered) {
            if (this == PAGE_ARROW) {
                boolean highlight = enabled && hovered;
                graphics.renderOutline(x, y, width, height, highlight ? 0xFFFFFFFF : 0xFF888888);
                graphics.drawString(
                        font,
                        label,
                        x + (width - font.width(label)) / 2,
                        y + 4,
                        enabled ? 0xFF404040 : 0xFF888888,
                        false);
                return;
            }
            GuiTextures.blitNineSlice(graphics, GuiTextures.LEGACY_BUTTON, x, y, width, height);
            if (this == DETAILS) {
                graphics.drawString(
                        font,
                        label,
                        x + (width - font.width(label)) / 2,
                        y + Math.max(0, (height - font.lineHeight) / 2),
                        hovered ? 0xFF202020 : 0xFF404040,
                        false);
                return;
            }
            boolean outline = enabled && hovered;
            boolean outlineLast = this == DESIGN || this == TOOL;
            if (outline && !outlineLast) {
                graphics.renderOutline(x, y, width, height, 0xFF205A70);
            }
            String text = switch (this) {
                case EDITOR -> font.plainSubstrByWidth(label.getString(), Math.max(0, width - 4));
                case DESIGN -> font.plainSubstrByWidth(label.getString(), Math.max(1, width - 6));
                case TOOL -> font.plainSubstrByWidth(label.getString(), width - 8);
                default -> label.getString();
            };
            int textY = y + switch (this) {
                case EDITOR -> (height - font.lineHeight) / 2;
                case TOOL -> 6;
                default -> 5;
            };
            int textColor = enabled ? 0xFF202020 : 0xFF888888;
            graphics.drawString(font, text, x + (width - font.width(text)) / 2, textY, textColor, false);
            if (outline && outlineLast) {
                graphics.renderOutline(x, y, width, height, 0xFF205A70);
            }
        }
    }

    private record Button(
                          ScreenRectangle bounds,
                          int z,
                          ButtonPresets.Preset preset,
                          Style style,
                          BooleanSupplier enabled,
                          Runnable onPress) {}

    private final List<Button> buttons = new ArrayList<>();
    private final Style style;

    public GuiButtons() {
        this(Style.EDITOR);
    }

    public GuiButtons(Style style) {
        this.style = style;
    }

    public void addButton(int x, int y, int z, int width, int height, ButtonPresets.Preset preset, Runnable onPress) {
        addButton(x, y, z, width, height, preset, () -> true, onPress);
    }

    public void addButton(int x, int y, int z, int width, int height, ButtonPresets.Preset preset, BooleanSupplier enabled, Runnable onPress) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Button dimensions must be positive");
        }
        var bounds = new ScreenRectangle(x, y, width, height);
        buttons.add(new Button(bounds, z, preset, preset.style() == null ? style : preset.style(), enabled, onPress));
        buttons.sort(Comparator.comparingInt(Button::z));
    }

    private @Nullable Button buttonAt(double x, double y) {
        for (var button : buttons.reversed()) {
            var bounds = button.bounds();
            if (x >= bounds.left() && x < bounds.right() && y >= bounds.top() && y < bounds.bottom()) {
                return button;
            }
        }
        return null;
    }

    public boolean contains(int originX, int originY, double mouseX, double mouseY) {
        return buttonAt(mouseX - originX, mouseY - originY) != null;
    }

    /** A disabled foreground button still consumes the click. */
    public boolean click(int originX, int originY, double mouseX, double mouseY) {
        var button = buttonAt(mouseX - originX, mouseY - originY);
        if (button == null) {
            return false;
        }
        if (button.enabled().getAsBoolean()) {
            button.onPress().run();
        }
        return true;
    }

    public void draw(GuiGraphics graphics, Font font, int originX, int originY, double mouseX, double mouseY) {
        var hovered = buttonAt(mouseX - originX, mouseY - originY);
        for (var button : buttons) {
            var bounds = button.bounds();
            graphics.pose().pushPose();
            try {
                graphics.pose().translate(0, 0, button.z());
                button.style().draw(
                        graphics,
                        font,
                        originX + bounds.left(),
                        originY + bounds.top(),
                        bounds.width(),
                        bounds.height(),
                        button.preset().label(),
                        button.enabled().getAsBoolean(),
                        hovered == button);
            } finally {
                graphics.pose().popPose();
            }
        }
    }
}
