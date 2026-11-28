package com.lw.modularmachine.integration.emi;

import com.lw.modularmachine.client.preview.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.MachineDetailsScreen;
import com.lw.modularmachine.client.preview.StructureThumbnail;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.client.gui.GuiButtons;
import dev.emi.emi.api.widget.Bounds;
import dev.emi.emi.api.widget.Widget;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/** EMI layout and input adapter for the shared structure preview API. */
final class EmiStructurePreviewWidget extends Widget {
  private static final int DETAILS_HEIGHT = 20;
  private final int x, y, width, height;
  private final StructureThumbnail thumbnail;
  private final GuiButtons buttons = new GuiButtons();
  private long lastCycle = Util.getMillis();
  private int step;
  private int dragButton = -1;

  EmiStructurePreviewWidget(ClientMachineCatalog.Machine machine, int x, int y, int width, int height) {
    this.x = x;
    this.y = y;
    this.width = width;
    this.height = height;
    thumbnail = new StructureThumbnail(machine, x, y, width, Math.max(1, height - DETAILS_HEIGHT - 4));
    buttons.addButton(
        8,
        height - DETAILS_HEIGHT,
        0,
        Math.max(1, width - 16),
        DETAILS_HEIGHT,
        ButtonPresets.VIEW_DETAILS,
        () -> Minecraft.getInstance().setScreen(new MachineDetailsScreen(machine)));
  }

  @Override
  public Bounds getBounds() {
    return new Bounds(x, y, width, height);
  }

  @Override
  public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
    EmiPreviewInput.rendered(this, new Matrix4f(graphics.pose().last().pose()));
    if (Util.getMillis() - lastCycle >= 1500) {
      step++;
      lastCycle = Util.getMillis();
    }
    thumbnail.draw(graphics, step);
    buttons.draw(graphics, Minecraft.getInstance().font, x, y, mouseX, mouseY);
  }

  @Override
  public boolean mouseClicked(int mouseX, int mouseY, int button) {
    if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && buttons.click(x, y, mouseX, mouseY)) {
      return true;
    }
    if (thumbnail.contains(mouseX, mouseY)
        && (button == GLFW.GLFW_MOUSE_BUTTON_LEFT || button == GLFW.GLFW_MOUSE_BUTTON_RIGHT)) {
      dragButton = button;
      return true;
    }
    return false;
  }

  boolean isDragging() {
    return dragButton != -1;
  }

  boolean drag(int button, double dx, double dy) {
    if (dragButton != button) {
      return false;
    }
    thumbnail.drag(button == GLFW.GLFW_MOUSE_BUTTON_LEFT, dx, dy);
    return true;
  }

  boolean releaseButton(int button) {
    if (dragButton != button) {
      return false;
    }
    stopDragging();
    return true;
  }

  void stopDragging() {
    dragButton = -1;
  }

  boolean scroll(double mouseX, double mouseY, double amount) {
    return thumbnail.scroll(mouseX, mouseY, amount);
  }

  void release() {
    stopDragging();
    thumbnail.close();
  }

  @Override
  public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
    return false;
  }
}
