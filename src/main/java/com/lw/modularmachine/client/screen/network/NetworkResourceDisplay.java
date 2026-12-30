package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.client.resource.ChemicalDisplay;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;

/**
 * Draws the icon, optional compact count and name shown for exact network
 * resources.
 */
final class NetworkResourceDisplay {

    private NetworkResourceDisplay() {}

    static void drawResource(GuiGraphics graphics, Font font, NetworkHatchResource resource, long count, ScreenRectangle cell, boolean showQuantity) {
        if (resource == null || count <= 0) {
            return;
        }
        int x = cell.left(), y = cell.top();
        switch (resource) {
            case NetworkHatchResource.Item item -> graphics.renderItem(item.stack(), x, y);
            case NetworkHatchResource.Fluid fluid -> GuiTextures.fluidSprite(graphics, fluid.stack(), x, y, cell.width(), cell.height());
            case NetworkHatchResource.Chemical chemical -> ChemicalDisplay.describe(new ChemicalStackData(chemical.id(), 1)).draw(graphics, x, y, cell.width(), cell.height());
            default -> graphics.drawString(font, "?", x + 5, y + 4, 0xFFFFFF, true);
        }
        if (showQuantity) {
            GuiPanelDraw.slotQuantity(graphics, font, count, cell);
        }
    }

    static Component resourceName(NetworkHatchResource value) {
        return switch (value) {
            case NetworkHatchResource.Item item -> item.stack().getHoverName();
            case NetworkHatchResource.Fluid fluid -> fluid.stack().getHoverName();
            case NetworkHatchResource.Chemical chemical -> ChemicalDisplay.describe(new ChemicalStackData(chemical.id(), 1)).name();
            default -> Component.literal(value.kind().name());
        };
    }
}
