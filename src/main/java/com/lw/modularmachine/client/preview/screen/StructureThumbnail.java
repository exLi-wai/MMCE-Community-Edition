package com.lw.modularmachine.client.preview.screen;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.api.client.preview.PreviewCamera;
import com.lw.modularmachine.api.client.preview.PreviewRenderer;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.api.client.preview.PreviewViewport;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.client.gui.GuiButtons;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.lwjgl.glfw.GLFW;

/** One recipe viewer widget's minimum-length scene, camera and renderer. */
public final class StructureThumbnail implements AutoCloseable {
  public static final int WIDTH = 184;
  public static final int HEIGHT = 220;
  private final PreviewSceneData scene;
  private final PreviewViewport viewport;
  private final PreviewCamera camera = new PreviewCamera();
  private final PreviewRenderer renderer = PreviewRenderer.create();
  private final GuiButtons buttons = new GuiButtons();
  private boolean initialized;

  public StructureThumbnail(ClientMachineCatalog.Machine machine, int x, int y, int width, int height, int detailsHeight, int gap) {
    scene = new PreviewSceneData(
        machine.color(),
        machine.parts().stream().map(part -> new PreviewSceneData.Entry(part.offset(), part.alternatives(), List.of())).toList()
    );
    int previewHeight = Math.max(1, height - detailsHeight - gap);
    float scale = Math.max(.1F, Math.min(24F, Math.min(width, previewHeight) * .55F / scene.extent()));
    viewport = new PreviewViewport(x, y, width, previewHeight, scale);
    buttons.addButton(
        x + 8,
        y + height - detailsHeight,
        0,
        Math.max(1, width - 16),
        detailsHeight,
        ButtonPresets.VIEW_DETAILS,
        () -> Minecraft.getInstance().setScreen(new MachineDetailsScreen(machine)));
  }

  public void draw(GuiGraphics graphics, int step, double mouseX, double mouseY) {
    if (!initialized) {
      renderer.setScene(scene);
      initialized = true;
    }
    renderer.render(graphics, viewport, camera, PreviewRenderer.ALL_LAYERS, step);
    buttons.draw(graphics, Minecraft.getInstance().font, 0, 0, mouseX, mouseY);
  }

  public boolean overDetails(double x, double y) {
    return buttons.contains(0, 0, x, y);
  }

  public boolean clickDetails(double x, double y, int button) {
    return button == GLFW.GLFW_MOUSE_BUTTON_LEFT && buttons.click(0, 0, x, y);
  }

  public boolean contains(double mouseX, double mouseY) {
    return viewport.contains(mouseX, mouseY);
  }

  public void drag(boolean rotate, double dx, double dy) {
    if (rotate) {
      camera.rotate(dx, dy);
    } else {
      camera.pan(dx, dy);
    }
  }

  public boolean scroll(double x, double y, double amount) {
    if (!contains(x, y)) {
      return false;
    }
    camera.zoomBy(amount);
    return true;
  }

  @Override
  public void close() {
    renderer.close();
  }
}
