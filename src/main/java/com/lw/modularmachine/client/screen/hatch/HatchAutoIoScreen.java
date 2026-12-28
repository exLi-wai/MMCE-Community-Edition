package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.client.screen.InputGroupWidgets;
import com.lw.modularmachine.client.screen.MachineContainerScreen;
import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.HatchUiActions;
import com.lw.modularmachine.client.ui.HatchUiAutoAssembler;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.hatch.HatchAutoIoMenu;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** Hosts face configuration inside the hatch's open container. */
abstract class HatchAutoIoScreen<M extends AbstractContainerMenu & HatchAutoIoMenu> extends MachineContainerScreen<M> {

    private static final ResourceLocation GEAR = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/seetting.png");
    private @Nullable Button settings;
    private @Nullable HatchAutoIoPanel panel;
    private final HatchAutoIoEdits edits = new HatchAutoIoEdits();
    private int capturedButtons;
    private int pressedButtons;
    private @Nullable Button group;
    private HatchUiAutoAssembler.Host currentHost;
    private List<HatchChannelSpec> ioChannels = List.of();
    private HatchUiAutoAssembler.Screen assembled;

    HatchAutoIoScreen(M menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    protected abstract HatchUiAutoAssembler.Host host();

    protected abstract void mountLegacy(AbsoluteLayer panel);

    @Override
    protected final void init() {
        capturedButtons |= pressedButtons;
        pressedButtons = 0;
        currentHost = host();
        var definition = currentHost.definition();
        ioChannels = definition.hasSingleChannel() ? List.of() : definition.channels().stream()
                .filter(channel -> channel.spec().supportsAutoIoSettings()).toList();
        assembled = HatchUiAutoAssembler.DEFAULT.assemble(currentHost, width, height, this::mount);
        installUi(assembled.root(), assembled.panel().bounds(), assembled.generation());
        super.init();
        if (group != null) {
            addRenderableWidget(group);
        }
        if (settings != null) {
            addRenderableWidget(settings);
            if (panel != null) {
                panel.init(minecraft, width, height);
                settings.setFocused(false);
            }
        } else {
            panel = null;
        }
    }

    private void mount(HatchUiAutoAssembler.Screen candidate) {
        var screen = candidate.panel();
        var bounds = screen.bounds();
        if (candidate.legacy()) {
            mountLegacy(screen);
        }
        var entry = menu.canGroupInput() ? InputGroupWidgets.entry(menu.containerId, bounds.x() + bounds.width(), bounds.y() + 4) : null;
        var gear = currentHost.actions().buttons().containsKey("auto_io.open") ? settingsButton(bounds.x(), bounds.y()) : null;
        if (entry != null) {
            candidate.root().exclude(() -> entry.visible ? entry.getRectangle() : null);
        }
        if (gear != null) {
            candidate.root().exclude(() -> gear.visible ? gear.getRectangle() : null);
            candidate.root().exclude(() -> panel == null ? null : panel.bounds());
            screen.add(new CustomDrawElement(UiLayer.OVERLAY, new UiBounds(-bounds.x(), -bounds.y(), width, height),
                    context -> renderPanel(context.graphics(), context.mouseX(), context.mouseY(), context.partialTick()))
                    .visibleWhen(UiBindingPredicate.flag("auto_io.open")).modalOnly());
        }
        publish(candidate.positions());
        group = entry;
        settings = gear;
    }

    @Override
    protected final void syncUiSlots() {
        if (assembled != null) {
            publish(assembled.positions());
        }
    }

    protected void publish(Map<Integer, Position> slots) {
        if (menu.positionSlots(slots)) {
            cancelSlotGesture();
        }
    }

    protected final boolean mayAct() {
        return minecraft.gameMode != null && minecraft.player != null && !minecraft.player.isSpectator();
    }

    protected final boolean holdingItem() {
        return minecraft.player != null && (!minecraft.player.getMainHandItem().isEmpty() || !minecraft.player.getOffhandItem().isEmpty());
    }

    protected final HatchUiActions singleActions(HatchDefinition definition, Action gauge) {
        var openGroup = menu.canGroupInput() ? new Action(this::mayAct, () -> group.onPress()) : null;
        var openSettings = menu.canConfigureAutoIo() ? settingsAction() : null;
        return HatchUiActions.single(definition, openGroup, gauge, openSettings,
                () -> mayAct() && menu.mayEditAutoIo() && edits.canSend(), this::toggleFace);
    }

    protected final Action settingsAction() {
        return new Action(() -> panel == null, this::openPanel);
    }

    protected final UiBindingValue autoIoBinding(String key) {
        if (key.equals("auto_io.open")) {
            return new UiBindingValue.BooleanValue(isAutoIoPanelOpen());
        }
        if (key.startsWith("auto_io.")) {
            return new HatchMenuModules.Faces(menu.autoIoMask(), menu.mayEditAutoIo()).get(key.substring("auto_io.".length()));
        }
        return UiBindingValue.EMPTY;
    }

    private Button settingsButton(int left, int top) {
        var label = ioChannels.isEmpty() ? HatchAutoIoPanel.title(menu) : Component.translatable("gui.mmcece.port_auto_io.settings");
        var button = new Button(
                Math.max(0, left - 20),
                top + 4,
                20,
                22,
                label,
                ignored -> openPanel(),
                narration -> narration.get()) {

            @Override
            protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                GuiPanelDraw.region(graphics, HatchAutoIoPanel.PLATE, getX(), getY(), 0, 0, 20, 22, 20, 22);
                GuiPanelDraw.region(graphics, GEAR, getX() + 2, getY() + 3, 0, 0, 16, 16, 16, 16);
                if (isHoveredOrFocused()) {
                    graphics.renderOutline(getX(), getY(), getWidth(), getHeight(), 0xFF205A70);
                }
            }
        };
        button.setTooltip(Tooltip.create(label));
        return button;
    }

    private void toggleFace(Direction face) {
        if (!ioChannels.isEmpty()) {
            currentHost.actions().face(panel.selectedChannel(), face).invoke();
            return;
        }
        syncEdits();
        if (menu.canConfigureAutoIo() && minecraft.gameMode != null) {
            int button = edits.click(face);
            if (button >= 0) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
            }
        }
    }

    private void openPanel() {
        if (panel != null || settings == null) {
            return;
        }
        cancelSlotGesture();
        setFocused(null);
        panel = new HatchAutoIoPanel(
                settings.getMessage(),
                minecraft.level,
                menu.hatchPosition(),
                edits,
                this::toggleFace,
                this::closePanel,
                ioChannels,
                this::syncEdits,
                leftPos,
                topPos + 4);
        syncEdits();
        panel.init(minecraft, width, height);
    }

    private void closePanel() {
        panel = null;
        uiRoot.clearFocus();
        setDragging(false);
        setFocused(settings);
    }

    private void syncEdits() {
        if (panel != null && minecraft.getLastInputType().isKeyboard()) {
            panel.syncKeyboardEdits(this::readFaces, this::afterKeyboardAction);
        } else {
            readFaces();
        }
    }

    private void readFaces() {
        if (currentHost.definition().hasSingleChannel()) {
            edits.synchronize(menu.autoIoMask(), menu.autoIoAcknowledgement(), menu.mayEditAutoIo());
        } else if (panel != null) {
            String name = Module.AUTO_IO.instanceId(panel.selectedChannel());
            var source = currentHost.bindings();
            boolean editable = source.get(name + ".editable") instanceof UiBindingValue.BooleanValue(boolean allowed) && allowed;
            edits.displayModule(source.integer(name + ".mask"), editable && mayAct());
        }
        if (panel != null) {
            panel.updatePermissions();
        }
    }

    @Override
    protected void updateNarrationState(NarrationElementOutput output) {
        if (panel == null) {
            super.updateNarrationState(output);
        } else {
            readFaces();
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

    public final List<Rect2i> autoIoExclusionAreas() {
        return uiExclusionAreas();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        refreshLayout();
        syncEdits();
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderPanel(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        GuiPanelDraw.at(graphics, 0, 0, 350, width, height, overlay -> panel.render(graphics, mouseX, mouseY, partialTick));
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        refreshLayout();
        capturedButtons &= ~(1 << button);
        pressedButtons |= 1 << button;
        if (panel == null) {
            var widget = settings != null && settings.isMouseOver(x, y) ? settings : group;
            if (widget == null || !widget.isMouseOver(x, y)) {
                return super.mouseClicked(x, y, button);
            }
            capturedButtons |= 1 << button;
            widget.mouseClicked(x, y, button);
            return true;
        }
        capturedButtons |= 1 << button;
        if (button == 0 && !panel.bounds().containsPoint((int) Math.floor(x), (int) Math.floor(y))) {
            closePanel();
        } else {
            syncEdits();
            panel.mouseClicked(x, y, button);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        refreshLayout();
        pressedButtons &= ~(1 << button);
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
        refreshLayout();
        if (panel != null) {
            panel.mouseDragged(x, y, button, dx, dy);
            return true;
        }
        return (capturedButtons & (1 << button)) != 0 || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        refreshLayout();
        return panel != null || pressedButtons != 0 || isQuickCrafting || super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        refreshLayout();
        if (panel != null) {
            syncEdits();
            panel.keyPressed(key, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        refreshLayout();
        return panel != null || super.keyReleased(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char value, int modifiers) {
        refreshLayout();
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
