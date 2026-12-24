package com.lw.modularmachine.client.resource;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.integration.mekanism.client.MekanismChemicalDisplay;
import com.lw.modularmachine.util.Mods;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Internal client boundary; core screens never resolve optional chemical
 * classes.
 */
public final class ChemicalDisplay {

    public record Appearance(ResourceLocation texture, int tint, Component name) {

        public void draw(GuiGraphics graphics, int x, int y, int width, int height) {
            GuiTextures.tintedSprite(graphics, texture, x, y, width, height, tint);
        }
    }

    public static Appearance describe(ChemicalStackData stack) {
        if (stack.isEmpty()) {
            return new Appearance(
                    MissingTextureAtlasSprite.getLocation(),
                    0xFFFFFF,
                    Component.translatable("message.mmcece.chemical_empty"));
        }
        if (Mods.MEKANISM.isLoaded()) {
            return MekanismChemicalDisplay.describe(stack.chemical());
        }

        return new Appearance(
                MissingTextureAtlasSprite.getLocation(),
                0xFFFFFF,
                Component.literal(stack.chemical().toString()));
    }

    private ChemicalDisplay() {}
}
