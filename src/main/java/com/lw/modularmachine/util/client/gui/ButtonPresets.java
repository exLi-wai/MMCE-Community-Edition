package com.lw.modularmachine.util.client.gui;

import java.util.function.Supplier;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

@ApiStatus.Internal
public final class ButtonPresets {
  public static final Preset CLOSE = text(() -> Component.literal("X"));
  public static final Preset PREVIOUS = text(() -> Component.literal("<"));
  public static final Preset NEXT = text(() -> Component.literal(">"));
  public static final Preset VIEW_DETAILS = new Preset(
      () -> Component.translatable("jei.mmcece.view_details"),
      GuiButtons.Style.DETAILS);

  /**
   * A label can track live page state. A null style uses the host's text layout.
   */
  public record Preset(Supplier<Component> text, @Nullable GuiButtons.Style style) {
    public Component label() {
      return text.get();
    }
  }

  private ButtonPresets() {
  }

  public static Preset text(Supplier<Component> label) {
    return new Preset(label, null);
  }
}
