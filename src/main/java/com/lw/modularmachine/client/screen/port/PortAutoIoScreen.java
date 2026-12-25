package com.lw.modularmachine.client.screen.port;

import com.lw.modularmachine.client.screen.MachineContainerScreen;
import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.port.PortAutoIoMenu;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Hosts face configuration inside the port's open container. */
abstract class PortAutoIoScreen<M extends AbstractContainerMenu & PortAutoIoMenu> extends MachineContainerScreen<M> {

    private static final ResourceLocation GEAR = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/seetting.png");
    private @Nullable Button settings;
    private @Nullable PortAutoIoPanel panel;
    private final PortAutoIoEdits edits = new PortAutoIoEdits();
    private int capturedButtons;

    PortAutoIoScreen(M menu, Inventory inventory, Component title, ResourceLocation background, int height) {
        super(menu, inventory, title, background, height);
    }

    @Override
    protected void init() {
        super.init();
        settings = null;
        if (!menu.canConfigureAutoIo()) {
            panel = null;
            return;
        }
        var label = PortAutoIoPanel.title(menu);
        settings = addRenderableWidget(
                new Button(
                        Math.max(0, leftPos - 20),
                        topPos + 4,
                        20,
                        22,
                        label,
                        button -> openPanel(),
                        narration -> narration.get()) {

                    @Override
                    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                        GuiPanelDraw.region(graphics, PortAutoIoPanel.PLATE, getX(), getY(), 0, 0, 20, 22, 20, 22);
                        GuiPanelDraw.region(graphics, GEAR, getX() + 2, getY() + 3, 0, 0, 16, 16, 16, 16);
                        if (isHoveredOrFocused()) {
                            graphics.renderOutline(getX(), getY(), getWidth(), getHeight(), 0xFF205A70);
                        }
                    }
                });
        settings.setTooltip(Tooltip.create(label));
        if (panel != null) {
            panel.init(minecraft, width, height);
            settings.setFocused(false);
        }
    }

    private void openPanel() {
        if (panel != null || !menu.canConfigureAutoIo()) {
            return;
        }
        hoveredSlot = null;
        clearDraggingState();
        isQuickCrafting = false;
        quickCraftSlots.clear();
        setDragging(false);
        setFocused(null);
        syncEdits();
        panel = new PortAutoIoPanel(
                settings.getMessage(),
                minecraft.level,
                menu.portPosition(),
                edits,
                face -> {
                    syncEdits();
                    if (menu.canConfigureAutoIo() && minecraft.gameMode != null) {
                        int button = edits.click(face);
                        if (button >= 0) {
                            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
                        }
                    }
                },
                this::closePanel,
                leftPos,
                topPos + 4);
        panel.init(minecraft, width, height);
    }

    private void closePanel() {
        panel = null;
        setDragging(false);
        setFocused(settings);
    }

    private void syncEdits() {
        if (panel != null && minecraft.getLastInputType().isKeyboard()) {
            panel.syncKeyboardEdits(
                    menu.autoIoMask(),
                    menu.autoIoAcknowledgement(),
                    menu.mayEditAutoIo(),
                    this::afterKeyboardAction);
        } else {
            edits.synchronize(menu.autoIoMask(), menu.autoIoAcknowledgement(), menu.mayEditAutoIo());
        }
    }

    @Override
    protected void updateNarrationState(NarrationElementOutput output) {
        if (panel == null) {
            super.updateNarrationState(output);
        } else {
            edits.synchronize(menu.autoIoMask(), menu.autoIoAcknowledgement(), menu.mayEditAutoIo());
            panel.narrate(output, minecraft.getLastInputType().isKeyboard());
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        syncEdits();
        if (panel != null) {
            panel.tick();
        }
    }

    public final boolean isAutoIoPanelOpen() {
        return panel != null;
    }

    /** Keep native button focus, narration and drag capture in the existing child screen. */
    protected final void mountAutoIo(AbsoluteLayer screen) {
        if (settings != null) {
            uiRoot.exclude(settings::getRectangle);
        }
        screen.add(new CustomDrawElement(UiLayer.OVERLAY, new UiBounds(-screen.bounds().x(), -screen.bounds().y(), width, height),
                context -> renderPanel(context.graphics(), context.mouseX(), context.mouseY(), context.partialTick()))
                .visibleWhen(UiBindingPredicate.flag("auto_io.open")).modalOnly());
        uiRoot.exclude(() -> panel == null ? null : panel.bounds());
    }

    public final List<Rect2i> autoIoExclusionAreas() {
        if (uiRoot != null) {
            return uiRoot.exclusionAreas();
        }
        if (settings == null) {
            return List.of();
        }
        var tab = new Rect2i(settings.getX(), settings.getY(), settings.getWidth(), settings.getHeight());
        if (panel == null) {
            return List.of(tab);
        }
        var bounds = panel.bounds();
        return List.of(tab, new Rect2i(bounds.left(), bounds.top(), bounds.width(), bounds.height()));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (panel == null) {
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        syncEdits();
        if (uiRoot != null) {
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        super.render(graphics, -1000, -1000, partialTick);
        renderPanel(graphics, mouseX, mouseY, partialTick);
    }

    private void renderPanel(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        GuiPanelDraw.at(graphics, 0, 0, 350, width, height, overlay -> panel.render(graphics, mouseX, mouseY, partialTick));
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (panel == null && (settings == null || !settings.isMouseOver(x, y))) {
            return super.mouseClicked(x, y, button);
        }
        capturedButtons |= 1 << button;
        if (panel == null) {
            settings.mouseClicked(x, y, button);
        } else if (button == 0 && !panel.bounds().containsPoint((int) Math.floor(x), (int) Math.floor(y))) {
            closePanel();
        } else {
            panel.mouseClicked(x, y, button);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        boolean captured = (capturedButtons & (1 << button)) != 0;
        capturedButtons &= ~(1 << button);
        if (panel != null) {
            panel.mouseReleased(x, y, button);
            return true;
        }
        return captured || super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (panel != null) {
            panel.mouseDragged(x, y, button, dx, dy);
            return true;
        }
        return (capturedButtons & (1 << button)) != 0 || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        return panel != null || super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (panel != null) {
            panel.keyPressed(key, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        return panel != null || super.keyReleased(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char value, int modifiers) {
        return panel != null || super.charTyped(value, modifiers);
    }

    @Override
    public void onClose() {
        if (panel != null) {
            closePanel();
        } else {
            super.onClose();
        }
    }
}
