package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.api.client.controller.ControllerClientEvents.GuiEvent;
import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.screen.MachineContainerScreen;
import com.lw.modularmachine.client.ui.ControllerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.menu.controller.ControllerMenu;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** One open menu, replaceable presentation. Resource reloads reuse the last tick's script proposal. */
abstract class ControllerScreen<M extends AbstractContainerMenu & ControllerMenu> extends MachineContainerScreen<M> {

    private final ControllerUiAssembler.Layout layout;
    private final Set<String> overrides;
    private ControllerUiAssembler current;
    private GuiEvent event;
    private boolean showInfo = true;

    ControllerScreen(M menu, Inventory inventory, Component title, ControllerUiAssembler.Layout layout, Set<String> overrides) {
        super(menu, inventory, title);
        this.layout = layout;
        this.overrides = overrides;
    }

    abstract UiBindingValue binding(String key);

    abstract void mount(ControllerUiAssembler candidate, Map<String, Action> actions);

    void installed(ControllerUiAssembler screen) {}

    void actions(Map<String, Action> actions) {}

    GuiEvent guiEvent() {
        return null;
    }

    @Override
    protected final void init() {
        var actions = new HashMap<String, Action>();
        if (layout != ControllerUiAssembler.Layout.PARALLEL) {
            actions.put("controller.toggle_info", new Action(() -> true, () -> showInfo = !showInfo));
        }
        actions(actions);
        var candidate = ControllerUiAssembler.assemble(menu, layout, width, height, this::binding, overrides, actions, ui -> mount(ui, actions));
        boolean first = current == null;
        if (!first) {
            current.controls().clear();
        }
        current = candidate;
        installUi(current.root(), current.panel().bounds(), UiTemplateLoader.INSTANCE.generation());
        super.init();
        installed(current);
        if (first) {
            refreshEvent();
        } else {
            updateControls();
        }
    }

    @Override
    protected void syncUiSlots() {
        if (menu.positionSlots(uiRoot.slotPositions())) {
            cancelSlotGesture();
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshEvent();
        syncUiSlots();
    }

    private void refreshEvent() {
        try {
            event = guiEvent();
        } catch (RuntimeException invalidContext) {
            event = null;
        }
        updateControls();
    }

    private void updateControls() {
        try {
            current.controls().update(event == null ? null : event.getUi());
        } catch (RuntimeException invalidProposal) {
            // A rejected command list must not retain old buttons or discard independent extraInfo lines.
            current.controls().clear();
        }
    }

    final void mountStatus(ControllerUiAssembler ui, UiBounds original, Consumer<GuiGraphics> paint) {
        var area = ui.place("status", original);
        var rule = ui.rule("status");
        ui.panel().add(new CustomDrawElement(rule.layerOr(UiLayer.FOREGROUND), area, c -> {
            // Preserve the original pre-scale origin, including its fractional pixel rounding.
            var pose = c.graphics().pose();
            pose.translate(-original.x(), -original.y(), 0);
            c.panel().scaled(ControllerStatusLabels.SCALE, () -> paint.accept(c.graphics()));
        }).visibleWhen(rule.visible()));
    }

    final void drawInfo(GuiGraphics graphics, int x, int y, int bottom) {
        if (showInfo && event != null) {
            ControllerClientPublisher.drawGui(event, graphics, font, x, y + 25, ControllerStatusLabels.TEXT_WIDTH, (int) (bottom / ControllerStatusLabels.SCALE));
        }
    }

    @Override
    public void removed() {
        if (current != null) {
            current.controls().clear();
        }
        event = null;
        current = null;
        super.removed();
        uiRoot = null;
    }
}
