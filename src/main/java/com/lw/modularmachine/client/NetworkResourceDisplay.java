package com.lw.modularmachine.client;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.machine.network.NetworkPortResource;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;

/**
 * Draws the icon, optional compact count and name shown for exact network
 * resources.
 */
final class NetworkResourceDisplay {
  private NetworkResourceDisplay() {
  }

  static void drawResource(GuiGraphics graphics, Font font, NetworkPortResource resource, long count, int x, int y, boolean showQuantity) {
    if (resource == null || count <= 0) {
      return;
    }
    switch (resource) {
      case NetworkPortResource.Item item -> graphics.renderItem(item.stack(), x, y);
      case NetworkPortResource.Fluid fluid -> {
        var stack = fluid.stack();
        var extension = IClientFluidTypeExtensions.of(stack.getFluidType());
        GuiTextures
            .tintedSprite(graphics, extension.getStillTexture(stack), x, y, 16, 16, extension.getTintColor(stack));
      }
      case NetworkPortResource.Chemical chemical -> {
        var appearance = ChemicalDisplay.describe(new ChemicalStackData(chemical.id(), 1));
        GuiTextures.tintedSprite(graphics, appearance.texture(), x, y, 16, 16, appearance.tint());
      }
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
    String[] units = {"k", "M", "G", "T", "P", "E"};
    double scaled = value;
    int index = -1;
    do {
      scaled /= 1000;
      index++;
    } while (scaled >= 1000 && index + 1 < units.length);

    return String.format(Locale.ROOT, "%.1f%s", scaled, units[index]);
  }

  static Component resourceName(NetworkPortResource value) {
    return switch (value) {
      case NetworkPortResource.Item item -> item.stack().getHoverName();
      case NetworkPortResource.Fluid fluid -> fluid.stack().getHoverName();
      case NetworkPortResource.Chemical chemical ->
        ChemicalDisplay.describe(new ChemicalStackData(chemical.id(), 1)).name();
      default -> Component.literal(value.kind().name());
    };
  }
}
