package com.lw.modularmachine.util.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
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

        public static final int MAX_EDGE = 4096;
        public static final long MAX_PIXELS = 16_777_216L;

        public Atlas {
            Objects.requireNonNull(texture);
            if (width < 1 || height < 1 || width > MAX_EDGE || height > MAX_EDGE || (long) width * height > MAX_PIXELS) {
                throw new IllegalArgumentException("Invalid atlas dimensions for " + texture);
            }
        }

        public void requireRegion(long u, long v, int regionWidth, int regionHeight) {
            if (u < 0 || v < 0 || regionWidth <= 0 || regionHeight <= 0 || u > (long) width - regionWidth || v > (long) height - regionHeight) {
                throw new IllegalArgumentException("Region outside atlas " + texture);
            }
        }

        public void draw(GuiGraphics graphics, int x, int y, int u, int v, int regionWidth, int regionHeight) {
            GuiPanelDraw.region(graphics, texture, x, y, u, v, regionWidth, regionHeight, width, height);
        }
    }

    /** Select once at assembly. Coordinates always describe the outer frame, including its border. */
    @FunctionalInterface
    public interface SlotFrame {

        SlotFrame PREPAINTED = (graphics, frame) -> {};
        SlotFrame VANILLA = (graphics, frame) -> {
            int x = frame.left(), y = frame.top(), right = frame.right(), bottom = frame.bottom();
            graphics.fill(x, y, right, bottom, 0xFFFFFFFF);
            graphics.fill(x, y, right - 1, bottom - 1, 0xFF373737);
            graphics.fill(x + 1, y + 1, right - 1, bottom - 1, 0xFF8B8B8B);
        };

        void draw(GuiGraphics graphics, ScreenRectangle frame);

        static SlotFrame atlas(Atlas atlas, int u, int v) {
            return (graphics, frame) -> atlas.draw(graphics, frame.left(), frame.top(), u, v, frame.width(), frame.height());
        }

        static SlotFrame select(boolean prepainted, NineSlice style, SlotFrame fallback) {
            if (prepainted) {
                return PREPAINTED;
            }
            if (style == null) {
                return fallback;
            }
            return (graphics, frame) -> blitNineSlice(graphics, style, frame.left(), frame.top(), frame.width(), frame.height());
        }
    }

    public static final NineSlice LEGACY_BUTTON = new NineSlice(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/button.png"),
            200,
            20,
            2);

    public record Borders(int left, int top, int right, int bottom) {

        public Borders(int border) {
            this(border, border, border, border);
        }

        public Borders {
            if (left < 0 || top < 0 || right < 0 || bottom < 0) {
                throw new IllegalArgumentException("Negative nine-slice border");
            }
        }
    }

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
                            Borders border) {

        public NineSlice(ResourceLocation texture, int u, int v, int width, int height, int textureWidth, int textureHeight, int border) {
            this(texture, u, v, width, height, textureWidth, textureHeight, new Borders(border));
        }

        public NineSlice(ResourceLocation texture, int width, int height, int border) {
            this(texture, 0, 0, width, height, width, height, border);
        }

        public NineSlice {
            new Atlas(texture, textureWidth, textureHeight).requireRegion(u, v, width, height);
            if ((long) border.left() + border.right() >= width || (long) border.top() + border.bottom() >= height) {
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

    private static int leadingEdge(int size, int leading, int trailing) {
        if (size >= leading + trailing) {
            return leading;
        }

        return (int) ((long) size * leading / (leading + trailing));
    }

    public static void slices(NineSlice source, int x, int y, int width, int height, SliceConsumer draw) {
        if (width <= 0 || height <= 0) {
            return;
        }
        var border = source.border();
        int left = leadingEdge(width, border.left(), border.right());
        int right = Math.min(border.right(), width - left);
        int top = leadingEdge(height, border.top(), border.bottom());
        int bottom = Math.min(border.bottom(), height - top);
        int centerWidth = width - left - right;
        for (int row = 0; row < 3; row++) {
            int sourceY, targetY, sourceHeight, targetHeight;
            switch (row) {
                case 0 -> {
                    sourceY = source.v();
                    targetY = y;
                    sourceHeight = top;
                    targetHeight = top;
                }
                case 1 -> {
                    sourceY = source.v() + border.top();
                    targetY = y + top;
                    sourceHeight = source.height() - border.top() - border.bottom();
                    targetHeight = height - top - bottom;
                }
                default -> {
                    sourceY = source.v() + source.height() - bottom;
                    targetY = y + height - bottom;
                    sourceHeight = bottom;
                    targetHeight = bottom;
                }
            }
            if (targetHeight <= 0) {
                continue;
            }
            if (left > 0) {
                draw.draw(x, targetY, left, targetHeight, source.u(), sourceY, left, sourceHeight);
            }
            if (centerWidth > 0) {
                int sourceWidth = source.width() - border.left() - border.right();
                draw.draw(x + left, targetY, centerWidth, targetHeight, source.u() + border.left(), sourceY, sourceWidth, sourceHeight);
            }
            if (right > 0) {
                int sourceX = source.u() + source.width() - right;
                draw.draw(x + width - right, targetY, right, targetHeight, sourceX, sourceY, right, sourceHeight);
            }
        }
    }
}
