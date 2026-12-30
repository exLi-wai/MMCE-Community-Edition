package com.lw.modularmachine.client.resource;

import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.minecraft.energy.EnergyDisplay;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

public final class HatchEnergyBar {

    public static final int X = 15;
    public static final int Y = 10;
    public static final int WIDTH = 20;
    public static final int HEIGHT = 61;
    private static final GuiTextures.Atlas BAR = new GuiTextures.Atlas(ResourceLocation.parse("mmcece:textures/gui/guibar.png"), 256, 256);

    private HatchEnergyBar() {}

    public static int fillPixels(long amount, long capacity) {
        if (amount <= 0 || capacity <= 0) {
            return 0;
        }

        return (int) Math.min(HEIGHT, Math.ceil((double) amount * HEIGHT / capacity));
    }

    public static void draw(GuiGraphics graphics, long amount, long capacity) {
        draw(graphics, amount, capacity, WIDTH, HEIGHT);
    }

    public static void draw(GuiGraphics graphics, long amount, long capacity, int width, int height) {
        if (width == WIDTH && height == HEIGHT) {
            drawNative(graphics, amount, capacity);
            return;
        }
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.scale((float) width / WIDTH, (float) height / HEIGHT, 1);
            drawNative(graphics, amount, capacity);
        } finally {
            pose.popPose();
        }
    }

    private static void drawNative(GuiGraphics graphics, long amount, long capacity) {
        BAR.draw(graphics, -1, -1, 14, 9, WIDTH + 2, HEIGHT + 2);
        int filled = fillPixels(amount, capacity);
        if (filled > 0) {
            int top = HEIGHT - filled;
            BAR.draw(graphics, 0, top, 196, top, WIDTH, filled);
        }
        ticks(graphics);
    }

    public static void ticks(GuiGraphics graphics) {
        BAR.draw(graphics, 0, 0, 176, 0, WIDTH, HEIGHT);
    }

    public static List<Component> tooltip(long amount, long capacity, long transferLimit) {
        return List.of(Component.translatable("message.mmcece.energy_port_unit",
                EnergyDisplay.format(amount), EnergyDisplay.format(capacity), EnergyDisplay.format(transferLimit), EnergyDisplay.unitComponent()));
    }
}
