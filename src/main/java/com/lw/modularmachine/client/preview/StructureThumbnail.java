package com.lw.modularmachine.client.preview;

import com.lw.modularmachine.api.client.preview.PreviewCamera;
import com.lw.modularmachine.api.client.preview.PreviewRenderer;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.api.client.preview.PreviewViewport;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.ApiStatus;

/** One recipe viewer widget's minimum-length scene, camera and renderer. */
@ApiStatus.Internal
public final class StructureThumbnail implements AutoCloseable {
  private final PreviewSceneData scene;
  private final PreviewViewport viewport;
  private final PreviewCamera camera = new PreviewCamera();
  private final PreviewRenderer renderer = PreviewRenderer.create();
  private boolean initialized;

  public StructureThumbnail(ClientMachineCatalog.Machine machine, int x, int y, int width, int height) {
    scene = new PreviewSceneData(
        machine.color(),
        machine.parts().stream().map(part -> new PreviewSceneData.Entry(part.offset(), part.alternatives(), List.of()))
            .toList());
    float scale = Math.max(.1F, Math.min(24F, Math.min(width, height) * .55F / scene.extent()));
    viewport = new PreviewViewport(x, y, width, height, scale);
  }

  public void draw(GuiGraphics graphics, int step) {
    if (!initialized) {
      renderer.setScene(scene);
      initialized = true;
    }
    renderer.render(graphics, viewport, camera, PreviewRenderer.ALL_LAYERS, step);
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
