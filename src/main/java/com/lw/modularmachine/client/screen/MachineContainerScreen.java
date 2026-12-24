package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

/**
 * Internal legacy inventory panels backed by a 256-pixel atlas and vanilla slot
 * tooltips.
 */
public abstract class MachineContainerScreen<M extends AbstractContainerMenu> extends AbstractContainerScreen<M> {

    protected static final ResourceLocation NUMERIC_INPUT_TEXTURE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/numeric_input.png");
    private final ResourceLocation background;

    protected MachineContainerScreen(M menu, Inventory inventory, Component title, ResourceLocation background, int height) {
        super(menu, inventory, title);
        this.background = background;
        imageWidth = 176;
        imageHeight = height;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        GuiPanelDraw.at(graphics, leftPos, topPos, 0, imageWidth, imageHeight, panel -> {
            panel.background(background, 256, 256);
            drawPanelContents(graphics, panel);
        });
    }

    protected void drawPanelContents(GuiGraphics graphics, GuiPanelDraw panel) {}

    protected final void drawSettingLabel(GuiGraphics graphics, int x, int y, String key, Object... args) {
        graphics.drawString(font, Component.translatable(key, args), x, y, 0xFFFFFF, true);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {}
}
