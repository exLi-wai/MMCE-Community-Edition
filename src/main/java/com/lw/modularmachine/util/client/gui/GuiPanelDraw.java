package com.lw.modularmachine.util.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Two-dimensional drawing in the current panel's GUI coordinates. */
public final class GuiPanelDraw {

    private final GuiGraphics graphics;
    private final int width;
    private final int height;

    private GuiPanelDraw(GuiGraphics graphics, int width, int height) {
        this.graphics = graphics;
        this.width = width;
        this.height = height;
    }

    public static void at(GuiGraphics graphics, int x, int y, int z, int width, int height, Consumer<GuiPanelDraw> draw) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x, y, z);
            draw.accept(new GuiPanelDraw(graphics, width, height));
        } finally {
            pose.popPose();
        }
    }

    public void background(ResourceLocation texture, int atlasWidth, int atlasHeight) {
        region(texture, 0, 0, 0, 0, width, height, atlasWidth, atlasHeight);
    }

    public static void trimmedText(GuiGraphics graphics, Font font, Component label, int x, int y, int maxWidth, int color) {
        graphics.drawString(font, font.plainSubstrByWidth(label.getString(), maxWidth), x, y, color, false);
    }

    public static void slotQuantity(GuiGraphics graphics, Font font, long count, ScreenRectangle cell) {
        quantity(graphics, font, compact(count), cell.right(), cell.bottom() - 4, .5F);
    }

    private static String compact(long value) {
        if (value < 1000) {
            return Long.toString(value);
        }
        String[] units = { "k", "M", "G", "T", "P", "E" };
        double scaled = value;
        int index = -1;
        do {
            scaled /= 1000;
            index++;
        } while (scaled >= 1000 && index + 1 < units.length);

        return String.format(Locale.ROOT, "%.1f%s", scaled, units[index]);
    }

    /** Draws a stack quantity at its right edge on the item overlay layer. */
    public static void quantity(GuiGraphics graphics, Font font, String text, int right, float top, float scale) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(right, top, 200);
            pose.scale(scale, scale, 1);
            graphics.drawString(font, text, -font.width(text), 0, 0xFFFFFFFF, true);
        } finally {
            pose.popPose();
        }
    }

    public void region(ResourceLocation texture, int x, int y, int u, int v, int width, int height, int atlasWidth, int atlasHeight) {
        region(graphics, texture, x, y, u, v, width, height, atlasWidth, atlasHeight);
    }

    /**
     * Draw a 1:1 atlas region in the coordinate system already supplied by a widget
     * or recipe viewer.
     */
    public static void region(GuiGraphics graphics, ResourceLocation texture, int x, int y, int u, int v, int width, int height, int atlasWidth, int atlasHeight) {
        graphics.blit(texture, x, y, u, v, width, height, atlasWidth, atlasHeight);
    }

    public void scaled(float scale, Runnable draw) {
        scaled(graphics, scale, draw);
    }

    public static void scaled(GuiGraphics graphics, float scale, Runnable draw) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.scale(scale, scale, 1F);
            draw.run();
        } finally {
            pose.popPose();
        }
    }

    public static void clipped(GuiGraphics graphics, ScreenRectangle bounds, Runnable draw) {
        clipped(graphics, bounds, () -> {
            draw.run();
            return null;
        });
    }

    public void clipped(ScreenRectangle bounds, Runnable draw) {
        clipped(graphics, bounds, draw);
    }

    public static <T> T clipped(GuiGraphics graphics, ScreenRectangle bounds, Supplier<T> draw) {
        var screen = screenBounds(graphics.pose().last().pose(), bounds);
        graphics.enableScissor(screen.left(), screen.top(), screen.right(), screen.bottom());
        try {
            return draw.get();
        } finally {
            graphics.disableScissor();
        }
    }

    /**
     * Vanilla 1.21.1 scissors take screen GUI pixels independently of the current
     * pose.
     */
    public static ScreenRectangle screenBounds(Matrix4f transform, ScreenRectangle bounds) {
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return ScreenRectangle.empty();
        }
        float left = Float.POSITIVE_INFINITY, top = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
        var point = new Vector3f();
        for (int corner = 0; corner < 4; corner++) {
            float x = corner % 2 == 0 ? bounds.left() : bounds.right();
            float y = corner < 2 ? bounds.top() : bounds.bottom();
            transform.transformPosition(x, y, 0, point);
            left = Math.min(left, point.x);
            top = Math.min(top, point.y);
            right = Math.max(right, point.x);
            bottom = Math.max(bottom, point.y);
        }
        int x = (int) Math.floor(left), y = (int) Math.floor(top);
        return new ScreenRectangle(x, y, (int) Math.ceil(right) - x, (int) Math.ceil(bottom) - y);
    }
}
