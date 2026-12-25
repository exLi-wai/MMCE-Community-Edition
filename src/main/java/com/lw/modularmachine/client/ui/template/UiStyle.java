package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.util.client.gui.GuiTextures;

/** A zero-border surface samples an atlas region. Positive borders preserve corners. */
public record UiStyle(GuiTextures.NineSlice background, GuiTextures.NineSlice slot, GuiTextures.NineSlice scrollBackground, GuiTextures.NineSlice button, int color, boolean shadow, float scale, int padding, int gap) {

    public static final UiStyle DEFAULT = new UiStyle(null, null, 0xFFFFFFFF, true, 1, 0, 0);

    public UiStyle(GuiTextures.NineSlice background, GuiTextures.NineSlice slot, int color, boolean shadow, float scale, int padding, int gap) {
        this(background, slot, null, null, color, shadow, scale, padding, gap);
    }

    public UiStyle {
        if (!Float.isFinite(scale) || scale < .25F || scale > 4 || padding < 0 || padding > 64 || gap < 0 || gap > 64) {
            throw new IllegalArgumentException("Invalid UI scale or spacing");
        }
    }
}
