package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.client.resource.ChemicalDisplay;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * Draws the icon, optional compact count and name shown for exact network
 * resources.
 */
final class NetworkResourceDisplay {

    private NetworkResourceDisplay() {}

    static void drawResource(GuiGraphics graphics, Font font, NetworkHatchResource resource, long count, int x, int y, boolean showQuantity) {
        if (resource == null || count <= 0) {
            return;
        }
        switch (resource) {
            case NetworkHatchResource.Item item -> graphics.renderItem(item.stack(), x, y);
            case NetworkHatchResource.Fluid fluid -> GuiTextures.fluidSprite(graphics, fluid.stack(), x, y, 16, 16);
            case NetworkHatchResource.Chemical chemical -> ChemicalDisplay.describe(new ChemicalStackData(chemical.id(), 1)).draw(graphics, x, y, 16, 16);
            default -> graphics.drawString(font, "?", x + 5, y + 4, 0xFFFFFF, true);
        }
        if (showQuantity) {
            GuiPanelDraw.quantity(graphics, font, compact(count), x + 16, y + 12, .5F);
        }
    }

    private static String compact(long value) {
        if (value < 1000) {
            return Long.toString(value);
        }
        String[] units = { "k", "M", "G", "T", "P", "E" };
        double scaled = value;
        int index = -1;
        do {
            scaled /= 1000;
            index++;
        } while (scaled >= 1000 && index + 1 < units.length);

        return String.format(Locale.ROOT, "%.1f%s", scaled, units[index]);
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
