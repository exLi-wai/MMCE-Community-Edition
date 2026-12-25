package com.lw.modularmachine.util.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.Objects;

/**
 * Internal client-only texture drawing. No pose, shader or input state is
 * retained.
 */
public final class GuiTextures {

    /** Pixel regions sampled at their native size from the same texture. */
    public record Atlas(ResourceLocation texture, int width, int height) {

        public void draw(GuiGraphics graphics, int x, int y, int u, int v, int regionWidth, int regionHeight) {
            GuiPanelDraw.region(graphics, texture, x, y, u, v, regionWidth, regionHeight, width, height);
        }
    }

    public static final NineSlice LEGACY_BUTTON = new NineSlice(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/button.png"),
            200,
            20,
            2);

    /**
     * Pixel coordinates describe one region of a texture, including its fixed
     * border.
     */
    public record NineSlice(
                            ResourceLocation texture,
                            int u,
                            int v,
                            int width,
                            int height,
                            int textureWidth,
                            int textureHeight,
                            int border) {

        public NineSlice(ResourceLocation texture, int width, int height, int border) {
            this(texture, 0, 0, width, height, width, height, border);
        }

        public NineSlice {
            Objects.requireNonNull(texture, "texture");
            if (u < 0 || v < 0 || width <= 0 || height <= 0 || textureWidth <= 0 || textureHeight <= 0 || u > textureWidth - width || v > textureHeight - height || border < 0 || (long) border * 2 >= width || (long) border * 2 >= height) {
                throw new IllegalArgumentException("Invalid nine-slice texture region");
            }
        }
    }

    private GuiTextures() {}

    public static void fluidSprite(GuiGraphics graphics, FluidStack fluid, int x, int y, int width, int height) {
        var extension = IClientFluidTypeExtensions.of(fluid.getFluidType());
        tintedSprite(graphics, extension.getStillTexture(fluid), x, y, width, height, extension.getTintColor(fluid));
    }

    /**
     * Draws a block-atlas sprite with an opaque RGB tint and restores the GUI's
     * white shader color.
     */
    public static void tintedSprite(GuiGraphics graphics, ResourceLocation texture, int x, int y, int width, int height, int tint) {
        var sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(texture);
        graphics.setColor((tint >> 16 & 255) / 255F, (tint >> 8 & 255) / 255F, (tint & 255) / 255F, 1);
        try {
            graphics.blit(x, y, 0, width, height, sprite);
        } finally {
            graphics.setColor(1, 1, 1, 1);
        }
    }

    /**
     * Keeps border pixels unscaled and stretches the interior/edge strips. If the
     * destination is smaller than both borders, only the fitting outer pixels are
     * drawn.
     */
    public static void blitNineSlice(GuiGraphics graphics, NineSlice source, int x, int y, int width, int height) {
        slices(source, x, y, width, height, (tx, ty, tw, th, sx, sy, sw, sh) -> graphics.blit(source.texture(), tx, ty, tw, th, sx, sy, sw, sh, source.textureWidth(), source.textureHeight()));
    }

    @FunctionalInterface
    public interface SliceConsumer {

        void draw(int x, int y, int width, int height, int u, int v, int sourceWidth, int sourceHeight);
    }

    public static void slices(NineSlice source, int x, int y, int width, int height, SliceConsumer draw) {
        if (width <= 0 || height <= 0) {
            return;
        }
        int border = source.border();
        int left = Math.min(border, width / 2);
        int right = Math.min(border, width - left);
        int top = Math.min(border, height / 2);
        int bottom = Math.min(border, height - top);
        for (int row = 0; row < 3; row++) {
            int sourceY = source.v() + (row == 0 ? 0 : row == 1 ? border : source.height() - bottom);
            int targetY = y + (row == 0 ? 0 : row == 1 ? top : height - bottom);
            int sourceHeight = row == 1 ? source.height() - 2 * border : row == 0 ? top : bottom;
            int targetHeight = row == 1 ? height - top - bottom : sourceHeight;
            for (int column = 0; column < 3; column++) {
                int sourceX = source.u() + (column == 0 ? 0 : column == 1 ? border : source.width() - right);
                int targetX = x + (column == 0 ? 0 : column == 1 ? left : width - right);
                int sourceWidth = column == 1 ? source.width() - 2 * border : column == 0 ? left : right;
                int targetWidth = column == 1 ? width - left - right : sourceWidth;
                if (targetWidth > 0 && targetHeight > 0) {
                    draw.draw(targetX, targetY, targetWidth, targetHeight, sourceX, sourceY, sourceWidth, sourceHeight);
                }
            }
        }
    }
}
