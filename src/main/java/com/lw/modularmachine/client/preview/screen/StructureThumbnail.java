package com.lw.modularmachine.client.preview.screen;

import com.lw.modularmachine.api.client.preview.PreviewCamera;
import com.lw.modularmachine.api.client.preview.PreviewRenderer;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.api.client.preview.PreviewViewport;
import com.lw.modularmachine.client.controller.ViewerModelPreview;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.render.CachedPreviewRenderer;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.client.gui.GuiButtons;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import org.lwjgl.glfw.GLFW;

import java.util.List;

/** One recipe viewer widget's minimum-length scene, camera and renderer. */
public final class StructureThumbnail implements AutoCloseable {

    public static final int WIDTH = 184;
    public static final int HEIGHT = 220;
    private final PreviewViewport viewport;
    private final PreviewCamera camera = new PreviewCamera();
    private final PreviewRenderer renderer;
    private final GuiButtons buttons = new GuiButtons();

    public StructureThumbnail(ClientMachineCatalog.Machine machine, int x, int y, int width, int height, int detailsHeight, int gap) {
        renderer = new CachedPreviewRenderer(new ViewerModelPreview(machine), () -> minimumScene(machine));
        int previewHeight = Math.max(1, height - detailsHeight - gap);
        viewport = new PreviewViewport(x, y, width, previewHeight, 1F);
        buttons.addButton(
                x + 8,
                y + height - detailsHeight,
                0,
                Math.max(1, width - 16),
                detailsHeight,
                ButtonPresets.VIEW_DETAILS,
                () -> Minecraft.getInstance().setScreen(new MachineDetailsScreen(machine)));
    }

    private static PreviewSceneData minimumScene(ClientMachineCatalog.Machine machine) {
        return new PreviewSceneData(
                machine.color(),
                machine.parts().stream().map(part -> new PreviewSceneData.Entry(part.offset(), part.alternatives(), List.of()))
                        .toList());
    }

    public void draw(GuiGraphics graphics, int step, double mouseX, double mouseY) {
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
