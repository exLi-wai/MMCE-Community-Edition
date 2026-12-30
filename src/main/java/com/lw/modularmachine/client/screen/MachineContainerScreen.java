package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.NativeWidgetElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.UiRoot;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.PositionedSlotMenu;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Shared vanilla slot rendering, template reloads and layered client input for machine containers.
 */
public abstract class MachineContainerScreen<M extends AbstractContainerMenu & PositionedSlotMenu> extends AbstractContainerScreen<M> {

    protected static final ResourceLocation NUMERIC_INPUT_TEXTURE = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/numeric_input.png");
    protected final ResourceLocation background;
    protected UiRoot uiRoot;
    private List<NativeWidgetElement> widgets = List.of();
    private float uiPartialTick;
    private long uiGeneration;
    private boolean rebuilding;
    private int pressedButtons, handledButtons, cancelledButtons;

    protected MachineContainerScreen(M menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.background = null;
    }

    protected MachineContainerScreen(M menu, Inventory inventory, Component title, ResourceLocation background, int height) {
        super(menu, inventory, title);
        this.background = background;
        imageWidth = 176;
        imageHeight = height;
    }

    protected final void installUi(UiRoot root, UiBounds bounds, long generation) {
        resetInput();
        uiRoot = root;
        uiGeneration = generation;
        imageWidth = bounds.width();
        imageHeight = bounds.height();
    }

    /** Legacy wheel targets cover the screen. Overlays and modal controls retain input priority. */
    protected final void mountWheel(ContainerUiAssembler ui, UiBindingPredicate visible, IntSupplier maximum, IntConsumer scroll) {
        var panel = ui.panel();
        var bounds = panel.bounds();
        var screen = new UiBounds(-bounds.x(), -bounds.y(), width, height);
        panel.add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, screen, c -> {}, (event, source, host) -> {
            if (event.kind() != UiEvent.Kind.SCROLL || event.dy() == 0 || maximum.getAsInt() <= 0) {
                return false;
            }
            scroll.accept(event.dy() > 0 ? 1 : -1);
            return true;
        }).visibleWhen(visible));
    }

    /** Changing modal or layout cancels all outstanding gestures, including the initiating press. */
    protected final void resetInput() {
        if (uiRoot != null) {
            uiRoot.clearFocus();
        }
        cancelledButtons |= pressedButtons;
        pressedButtons = handledButtons = 0;
        setFocused(null);
        cancelSlotGesture();
    }

    protected final boolean gestureInProgress() {
        return pressedButtons != 0 || isQuickCrafting;
    }

    protected final void cancelSlotGesture() {
        hoveredSlot = null;
        clearDraggingState();
        isQuickCrafting = false;
        quickCraftSlots.clear();
        setDragging(false);
    }

    protected final void refreshLayout() {
        if (uiRoot == null || rebuilding || uiGeneration == UiTemplateLoader.INSTANCE.generation()) {
            return;
        }
        rebuilding = true;
        try {
            rebuildWidgets();
        } finally {
            rebuilding = false;
        }
    }

    @Override
    protected void setInitialFocus() {
        if (uiRoot == null || !uiRoot.modal()) {
            super.setInitialFocus();
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshLayout();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        refreshLayout();
        if (uiRoot == null) {
            super.render(graphics, mouseX, mouseY, partialTick);
            renderTooltip(graphics, mouseX, mouseY);
            return;
        }
        uiPartialTick = partialTick;
        var root = uiRoot;
        root.beginFrame();
        try {
            syncUiSlots();
            boolean modal = root.modal();
            if (modal) {
                super.render(graphics, -1000, -1000, partialTick);
            } else {
                super.render(graphics, mouseX, mouseY, partialTick);
            }
            // Vanilla buffers tooltip text. Finish all scrolling overlays before submitting it.
            drawLayer(UiLayer.OVERLAY, graphics, mouseX, mouseY);
            if (!modal) {
                renderTooltip(graphics, mouseX, mouseY);
            }
        } finally {
            root.endFrame();
        }
    }

    /** Register vanilla children only after the loader has selected and validated the complete candidate. */
    protected final void initContainer(ContainerUiAssembler ui, long generation) {
        installUi(ui.root(), ui.panel().bounds(), generation);
        super.init();
        widgets = ui.widgets();
        for (var element : widgets) {
            addWidget(element.widget());
        }
        syncWidgets();
    }

    protected final void syncWidgets() {
        for (var element : widgets) {
            element.sync(uiRoot.windowBounds(), uiRoot.bindings());
            var widget = element.widget();
            if ((!widget.visible || !widget.active) && getFocused() == widget) {
                setFocused(null);
            }
        }
    }

    protected void syncUiSlots() {
        publish(uiRoot.slotPositions());
        syncWidgets();
    }

    protected void publish(Map<Integer, Position> slots) {
        if (menu.positionSlots(slots)) {
            cancelSlotGesture();
        }
    }

    /** Areas occupied by floating UI elements for JEI and EMI overlays. */
    public List<Rect2i> uiExclusionAreas() {
        refreshLayout();
        return uiRoot == null ? List.of() : uiRoot.exclusionAreas();
    }

    private boolean dispatch(UiEvent event) {
        refreshLayout();
        if (uiRoot == null) {
            return false;
        }
        syncUiSlots();
        if (!uiRoot.dispatch(event)) {
            return false;
        }
        syncUiSlots();
        return true;
    }

    @Override
    protected boolean hasClickedOutside(double x, double y, int left, int top, int button) {
        return super.hasClickedOutside(x, y, left, top, button) && (uiRoot == null || !uiRoot.covers(x, y));
    }

    private void drawLayer(UiLayer layer, GuiGraphics graphics, int x, int y) {
        long tick = minecraft.level == null ? 0 : minecraft.level.getGameTime();
        uiRoot.render(layer, graphics, font, x, y, tick, uiPartialTick);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        if (uiRoot != null) {
            drawLayer(UiLayer.BACKGROUND, graphics, mouseX, mouseY);
            drawLayer(UiLayer.BEHIND_SLOTS, graphics, mouseX, mouseY);
            return;
        }
        GuiPanelDraw.at(graphics, leftPos, topPos, 0, imageWidth, imageHeight, panel -> {
            panel.background(background, 256, 256);
            drawPanelContents(graphics, panel);
        });
    }

    protected void drawPanelContents(GuiGraphics graphics, GuiPanelDraw panel) {}

    protected final void drawSettingLabel(GuiGraphics graphics, int x, int y, String key, Object... args) {
        graphics.drawString(font, Component.translatable(key, args), x, y, 0xFFFFFF, true);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        if (uiRoot != null) {
            // Vanilla has already translated by the container origin for slot rendering.
            GuiPanelDraw.at(graphics, -leftPos, -topPos, 0, width, height,
                    ignored -> drawLayer(UiLayer.FOREGROUND, graphics, mouseX, mouseY));
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        refreshLayout();
        int bit = 1 << button;
        pressedButtons |= bit;
        cancelledButtons &= ~bit;
        handledButtons &= ~bit;
        if (dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, x, y, button, 0, 0))) {
            handledButtons |= bit;
            return true;
        }
        boolean handled = super.mouseClicked(x, y, button);
        // Vanilla assigns focus and dragging after invoking the native button's action.
        if ((cancelledButtons & bit) != 0) {
            setFocused(null);
            setDragging(false);
            return true;
        }

        return handled;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        refreshLayout();
        int bit = 1 << button;
        boolean cancelled = (cancelledButtons & bit) != 0;
        boolean handled = (handledButtons & bit) != 0;
        pressedButtons &= ~bit;
        handledButtons &= ~bit;
        cancelledButtons &= ~bit;
        return cancelled || dispatch(UiEvent.mouse(UiEvent.Kind.RELEASE, x, y, button, 0, 0)) || handled || super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        refreshLayout();
        int bit = 1 << button;
        return (cancelledButtons & bit) != 0 || dispatch(UiEvent.mouse(UiEvent.Kind.DRAG, x, y, button, dx, dy)) || (handledButtons & bit) != 0 || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        return dispatch(UiEvent.mouse(UiEvent.Kind.SCROLL, x, y, 0, dx, dy)) || super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return dispatch(UiEvent.key(UiEvent.Kind.KEY_PRESS, key, scanCode, modifiers)) || super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        return dispatch(UiEvent.key(UiEvent.Kind.KEY_RELEASE, key, scanCode, modifiers)) || super.keyReleased(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        return dispatch(UiEvent.key(UiEvent.Kind.CHAR, c, 0, modifiers)) || super.charTyped(c, modifiers);
    }

    @Override
    public void removed() {
        resetInput();
        widgets = List.of();
        super.removed();
    }
}
