package com.lw.modularmachine.api.client.gui;

import com.lw.modularmachine.api.client.controller.ControllerUi;

import net.minecraft.resources.ResourceLocation;

/** A native-size UV region. A ratio binding selects the frame when present, otherwise ticks advance it. */
public record GuiTextureRegion(ResourceLocation texture, int textureWidth, int textureHeight, int u, int v,
                               int frameCount, int stepU, int stepV, int ticksPerFrame, String binding) {

    public GuiTextureRegion {
        ControllerUi.checkedTexture(texture.toString());
        if (binding != null) {
            ControllerUi.checkedKey(binding);
        }
    }

    public GuiTextureRegion(ResourceLocation texture, int textureWidth, int textureHeight, int u, int v) {
        this(texture, textureWidth, textureHeight, u, v, 1, 0, 0, 1, null);
    }
}
