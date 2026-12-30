package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.client.screen.InputGroupWidgets;
import com.lw.modularmachine.client.screen.MachineContainerScreen;
import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.HatchUiActions;
import com.lw.modularmachine.client.ui.HatchUiAutoAssembler;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.hatch.HatchAutoIoMenu;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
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

/** Hosts face configuration inside the hatch's open container. */
abstract class HatchAutoIoScreen<M extends AbstractContainerMenu & HatchAutoIoMenu> extends MachineContainerScreen<M> {

    private static final ResourceLocation GEAR = ResourceLocation
            .fromNamespaceAndPath("mmcece", "textures/gui/seetting.png");
    private @Nullable Button settings;
    private @Nullable HatchAutoIoPanel panel;
    private final HatchAutoIoEdits edits = new HatchAutoIoEdits();
    private @Nullable Button group;
    private HatchUiAutoAssembler.Host currentHost;
    private List<HatchChannelSpec> ioChannels = List.of();

    HatchAutoIoScreen(M menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    protected abstract HatchUiAutoAssembler.Host host();

    protected abstract void mountLegacy(AbsoluteLayer panel);

    @Override
    protected final void init() {
        if (panel != null) {
            panel.cancelInput();
        }
        currentHost = host();
        var definition = currentHost.definition();
        if (definition.hasSingleChannel()) {
            ioChannels = List.of();
        } else {
            ioChannels = definition.channels().stream().filter(HatchChannelSpec::supportsAutoIoSettings).toList();
        }
        var assembled = HatchUiAutoAssembler.DEFAULT.assemble(currentHost, width, height, this::mount);
        initContainer(assembled.ui(), assembled.generation());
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
        Button entry = null;
        if (menu.canGroupInput()) {
            entry = InputGroupWidgets.entry(menu.containerId, bounds.x() + bounds.width(), bounds.y() + 4);
        }
        Button gear = null;
        if (currentHost.actions().buttons().containsKey("auto_io.open")) {
            gear = settingsButton(bounds.x(), bounds.y());
        }
        mountEntry(candidate, entry);
        mountEntry(candidate, gear);
        if (gear != null) {
            candidate.root().exclude(() -> panel == null ? null : panel.bounds());
            candidate.root().mountModal(width, height, () -> panel,
                    context -> renderPanel(context.graphics(), context.mouseX(), context.mouseY(), context.partialTick()));
        }
        publish(candidate.positions());
        group = entry;
        settings = gear;
    }

    private void mountEntry(HatchUiAutoAssembler.Screen candidate, @Nullable Button button) {
        if (button == null) {
            return;
        }
        var window = candidate.panel().bounds();
        var area = new UiBounds(button.getX() - window.x(), button.getY() - window.y(), button.getWidth(), button.getHeight());
        // Vanilla renders and narrates the entry. Shield non-left clicks from the container too.
        candidate.root().exclude(() -> button.visible ? button.getRectangle() : null);
        candidate.panel().add(new CustomDrawElement(UiLayer.OVERLAY, area, c -> {}, (event, source, host) -> {
            if (event.kind() != UiEvent.Kind.PRESS) {
                return false;
            }
            button.mouseClicked(event.x() + button.getX(), event.y() + button.getY(), event.code());
            return true;
        }).visibleWhen(source -> button.visible));
    }

    protected final boolean mayAct() {
        return minecraft.gameMode != null && minecraft.player != null && !minecraft.player.isSpectator();
    }

    protected final boolean holdingItem() {
        return minecraft.player != null && (!minecraft.player.getMainHandItem().isEmpty() || !minecraft.player.getOffhandItem().isEmpty());
    }

    protected final HatchUiActions singleActions(HatchDefinition definition, Action gauge) {
        Action openGroup = null;
        if (menu.canGroupInput()) {
            openGroup = new Action(this::mayAct, () -> group.onPress());
        }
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
        Component label;
        if (ioChannels.isEmpty()) {
            label = HatchAutoIoPanel.title(menu);
        } else {
            label = Component.translatable("gui.mmcece.port_auto_io.settings");
        }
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
        resetInput();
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
        panel.cancelInput();
        panel = null;
        resetInput();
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
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        refreshLayout();
        return panel == null && gestureInProgress() || super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public void removed() {
        if (panel != null) {
            panel.cancelInput();
            panel = null;
        }
        super.removed();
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
