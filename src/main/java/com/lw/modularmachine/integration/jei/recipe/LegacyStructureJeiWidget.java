package com.lw.modularmachine.integration.jei.recipe;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.screen.StructureThumbnail;
import com.lw.modularmachine.integration.jei.MachineJeiPlugin;
import com.lw.modularmachine.util.client.gui.ButtonPresets;
import com.lw.modularmachine.util.minecraft.registry.RegisteredMachineItems;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.resources.ResourceLocation;

import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.inputs.IJeiGuiEventListener;
import mezz.jei.api.gui.widgets.IRecipeWidget;
import org.lwjgl.glfw.GLFW;

/** JEI layout and input adapter for the shared structure preview API. */
final class LegacyStructureJeiWidget implements IRecipeWidget, IJeiGuiEventListener {

    private static final ScreenRectangle AREA = new ScreenRectangle(
            0,
            0,
            StructureThumbnail.WIDTH,
            StructureThumbnail.HEIGHT);
    private static final int BUTTON_HEIGHT = Math.min(20, Math.max(14, AREA.height() / 11));
    private final ResourceLocation machineId;
    private final StructureThumbnail thumbnail;
    private boolean dragging;

    LegacyStructureJeiWidget(ClientMachineCatalog.Machine machine) {
        machineId = machine.id();
        thumbnail = new StructureThumbnail(machine, 0, 0, AREA.width(), AREA.height(), BUTTON_HEIGHT, 0);
    }

    @Override
    public ScreenPosition getPosition() {
        return AREA.position();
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
        thumbnail.draw(graphics, (int) (Util.getMillis() / 1500), mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (thumbnail.clickDetails(x, y, button)) {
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
        if (thumbnail.overDetails(x, y)) {
            tooltip.add(ButtonPresets.VIEW_DETAILS.label());
        }
    }

    @Override
    public boolean keyPressed(double x, double y, int key, int scan, int modifiers) {
        if (x >= 0 && x < AREA.width() && y >= 0 && y < 26 && key == GLFW.GLFW_KEY_A) {
            MachineJeiPlugin.bookmark(RegisteredMachineItems.blueprint(machineId));
            return true;
        }
        return false;
    }
}
