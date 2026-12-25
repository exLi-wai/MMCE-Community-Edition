package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRoot;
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
    protected final ResourceLocation background;
    protected UiRoot uiRoot;
    private float uiPartialTick;

    protected MachineContainerScreen(M menu, Inventory inventory, Component title, ResourceLocation background, int height) {
        super(menu, inventory, title);
        this.background = background;
        imageWidth = 176;
        imageHeight = height;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (uiRoot == null) {
            super.render(graphics, mouseX, mouseY, partialTick);
            renderTooltip(graphics, mouseX, mouseY);
            return;
        }
        uiPartialTick = partialTick;
        var root = uiRoot;
        root.beginFrame();
        try {
            boolean modal = root.modal();
            super.render(graphics, modal ? -1000 : mouseX, modal ? -1000 : mouseY, partialTick);
            if (!modal) {
                renderTooltip(graphics, mouseX, mouseY);
            }
            drawLayer(UiLayer.OVERLAY, graphics, mouseX, mouseY);
        } finally {
            root.endFrame();
        }
    }

    private void drawLayer(UiLayer layer, GuiGraphics graphics, int x, int y) {
        long tick = minecraft.level == null ? 0 : minecraft.level.getGameTime();
        uiRoot.render(layer, graphics, font, x, y, tick, uiPartialTick);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        if (uiRoot != null) {
            drawLayer(UiLayer.BACKGROUND, graphics, mouseX, mouseY);
            drawLayer(UiLayer.BEHIND_SLOTS, graphics, mouseX, mouseY);
            return;
        }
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
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        if (uiRoot != null) {
            // Vanilla has already translated by the container origin for slot rendering.
            GuiPanelDraw.at(graphics, -leftPos, -topPos, 0, width, height,
                    ignored -> drawLayer(UiLayer.FOREGROUND, graphics, mouseX, mouseY));
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        return uiRoot != null && uiRoot.dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, x, y, button, 0, 0)) || super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        return uiRoot != null && uiRoot.dispatch(UiEvent.mouse(UiEvent.Kind.RELEASE, x, y, button, 0, 0)) || super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return uiRoot != null && uiRoot.dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, x, y, button, dx, dy)) || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        return uiRoot != null && uiRoot.dispatch(UiEvent.mouse(UiEvent.Kind.SCROLL, x, y, 0, dx, dy)) || super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return uiRoot != null && uiRoot.dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, key, scanCode, modifiers)) || super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        return uiRoot != null && uiRoot.dispatch(UiEvent.key(UiEvent.Kind.KEY_RELEASE, key, scanCode, modifiers)) || super.keyReleased(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        return uiRoot != null && uiRoot.dispatch(UiEvent.key(UiEvent.Kind.CHAR, c, 0, modifiers)) || super.charTyped(c, modifiers);
    }

    @Override
    public void removed() {
        if (uiRoot != null) {
            uiRoot.clearFocus();
        }
        super.removed();
    }
}
