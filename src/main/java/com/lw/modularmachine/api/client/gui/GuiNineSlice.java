package com.lw.modularmachine.api.client.gui;

import com.lw.modularmachine.api.client.controller.ControllerUi;

import net.minecraft.resources.ResourceLocation;

/** Fixed pixel borders around a source region. Use zero borders to stretch the whole region. */
public record GuiNineSlice(ResourceLocation texture, int u, int v, int width, int height, int textureWidth, int textureHeight,
                           int left, int top, int right, int bottom) {

    public GuiNineSlice {
        ControllerUi.checkedTexture(texture.toString());
    }

    public GuiNineSlice(ResourceLocation texture, int width, int height, int border) {
        this(texture, 0, 0, width, height, width, height, border, border, border, border);
    }
}
