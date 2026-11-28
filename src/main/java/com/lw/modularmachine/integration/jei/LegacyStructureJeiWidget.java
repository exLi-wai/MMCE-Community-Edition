package com.lw.modularmachine.integration.jei;

import com.lw.modularmachine.client.preview.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.MachineDetailsScreen;
import com.lw.modularmachine.client.preview.StructureThumbnail;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.client.gui.GuiButtons;
import com.lw.modularmachine.util.minecraft.registry.RegisteredMachineItems;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.inputs.IJeiGuiEventListener;
import mezz.jei.api.gui.widgets.IRecipeWidget;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.lwjgl.glfw.GLFW;

/** JEI layout and input adapter for the shared structure preview API. */
final class LegacyStructureJeiWidget implements IRecipeWidget, IJeiGuiEventListener {
  private static final ScreenRectangle AREA = new ScreenRectangle(0, 0, 184, 220);
  private static final int BUTTON_HEIGHT = Math.min(20, Math.max(14, AREA.height() / 11));
  private static final int PREVIEW_HEIGHT = Math.max(1, AREA.height() - BUTTON_HEIGHT);
  private final ClientMachineCatalog.Machine machine;
  private final StructureThumbnail thumbnail;
  private final GuiButtons buttons = new GuiButtons();
  private boolean dragging;

  LegacyStructureJeiWidget(ClientMachineCatalog.Machine machine) {
    this.machine = machine;
    thumbnail = new StructureThumbnail(machine, 0, 0, AREA.width(), PREVIEW_HEIGHT);
    int buttonWidth = Math.max(1, AREA.width() - 16);
    int left = Math.max(0, AREA.width() / 2 - buttonWidth / 2);
    buttons.addButton(
        left,
        AREA.height() - BUTTON_HEIGHT,
        0,
        buttonWidth,
        BUTTON_HEIGHT,
        ButtonPresets.VIEW_DETAILS,
        () -> Minecraft.getInstance().setScreen(new MachineDetailsScreen(machine)));
  }

  @Override
  public ScreenPosition getPosition() {
    return new ScreenPosition(0, 0);
  }

  @Override
  public ScreenRectangle getArea() {
    return AREA;
  }

  @Override
  public ScreenRectangle getScreenRectangle() {
    return getArea();
  }

  @Override
  public void drawWidget(GuiGraphics graphics, double mouseX, double mouseY) {
    thumbnail.draw(graphics, (int) (Util.getMillis() / 1500));
    buttons.draw(graphics, Minecraft.getInstance().font, 0, 0, mouseX, mouseY);
  }

  @Override
  public boolean mouseClicked(double x, double y, int button) {
    if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && buttons.click(0, 0, x, y)) {
      return true;
    }
    dragging = thumbnail.contains(x, y);
    return dragging;
  }
  @Override
  public boolean mouseReleased(double x, double y, int button) {
    boolean handled = dragging;
    dragging = false;
    return handled;
  }
  @Override
  public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
    if (!dragging) {
      return false;
    }
    thumbnail.drag(button == GLFW.GLFW_MOUSE_BUTTON_LEFT, dx, dy);
    return true;
  }
  @Override
  public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
    return thumbnail.scroll(x, y, scrollY);
  }
  @Override
  public void getTooltip(ITooltipBuilder tooltip, double x, double y) {
    if (buttons.contains(0, 0, x, y)) {
      tooltip.add(ButtonPresets.VIEW_DETAILS.label());
    }
  }

  @Override
  public boolean keyPressed(double x, double y, int key, int scan, int modifiers) {
    if (x >= 0 && x < 184 && y >= 0 && y < 26 && key == GLFW.GLFW_KEY_A) {
      MachineJeiPlugin.bookmark(RegisteredMachineItems.blueprint(machine.id()));
      return true;
    }
    return false;
  }
}
