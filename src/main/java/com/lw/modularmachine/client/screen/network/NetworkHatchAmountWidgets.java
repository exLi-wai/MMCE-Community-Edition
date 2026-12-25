package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures.Atlas;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.function.BiConsumer;

/**
 * AE resource artwork without linking the common hatch screen to AE menu
 * classes.
 */
final class NetworkHatchAmountWidgets {

    private static final Atlas ICONS = new Atlas(
            ResourceLocation.fromNamespaceAndPath("ae2", "textures/guis/states.png"),
            256,
            256);
    private static final ResourceLocation PATTERN_SLOT = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/pattern_slot_outline.png");
    /** Plate colour the outline texture was extracted from (154,159,180). */
    private static final int PATTERN_SLOT_PLATE = 0xFF9A9FB4;
    private static final ResourceLocation NORMAL = ResourceLocation.fromNamespaceAndPath("ae2", "button");
    private static final ResourceLocation HIGHLIGHTED = ResourceLocation
            .fromNamespaceAndPath("ae2", "button_highlighted");
    private static final ResourceLocation DISABLED = ResourceLocation.fromNamespaceAndPath("ae2", "button_disabled");

    private NetworkHatchAmountWidgets() {}

    /** AE2's standard 18x18 slot frame. */
    static void slotBackground(GuiGraphics graphics, int x, int y) {
        ICONS.draw(graphics, x, y, 192, 192, 18, 18);
    }

    /**
     * Blank-pattern outline drawn as the background of every provider pattern slot.
     */
    static void patternSlotBackground(GuiGraphics graphics, int x, int y) {
        graphics.fill(x, y, x + 16, y + 16, PATTERN_SLOT_PLATE);
        GuiPanelDraw.region(graphics, PATTERN_SLOT, x, y, 0, 0, 16, 16, 16, 16);
    }

    static Button gear(int x, int y, Runnable action) {
        var label = Component.translatable("menu.mmcece.network.amount");
        var button = new Button(x, y, 16, 16, label, ignored -> action.run(), narration -> narration.get()) {

            @Override
            protected boolean isValidClickButton(int button) {
                return button == 0 || button == 1;
            }

            @Override
            protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                int u = active && isHoveredOrFocused() ? 32 : 48;
                ICONS.draw(graphics, getX(), getY(), u, 64, 16, 16);
            }
        };
        button.setTooltip(Tooltip.create(label));
        return button;
    }

    static Button button(int x, int y, int width, Component label, Runnable action) {
        return widget(x, y, width, 20, label, action, (graphics, button) -> {
            background(graphics, button);
            graphics.drawCenteredString(
                    Minecraft.getInstance().font,
                    button.getMessage(),
                    button.getX() + button.getWidth() / 2,
                    button.getY() + 6,
                    button.active ? 0xE0E0E0 : 0xA0A0A0);
        });
    }

    static Button back(int x, int y, Runnable action) {
        return widget(x, y, 20, 20, Component.translatable("gui.back"), action, (graphics, button) -> {
            background(graphics, button);
            ICONS.draw(graphics, button.getX() + 2, button.getY() + 2, 96, 16, 16, 16);
        });
    }

    private static Button widget(int x, int y, int width, int height, Component label, Runnable action, BiConsumer<GuiGraphics, Button> draw) {
        return new Button(x, y, width, height, label, ignored -> action.run(), narration -> narration.get()) {

            @Override
            protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                draw.accept(graphics, this);
            }
        };
    }

    private static void background(GuiGraphics graphics, Button button) {
        ResourceLocation sprite = button.active ? button.isHoveredOrFocused() ? HIGHLIGHTED : NORMAL : DISABLED;
        graphics.blitSprite(sprite, button.getX(), button.getY(), button.getWidth(), button.getHeight());
    }
}
