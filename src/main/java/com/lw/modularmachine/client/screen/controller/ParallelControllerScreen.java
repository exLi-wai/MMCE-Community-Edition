package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.client.screen.IntegerFields;
import com.lw.modularmachine.client.ui.ControllerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.NativeWidgetElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ParallelControllerScreen extends ControllerScreen<ParallelControllerMenu> {

    private static final int[] STEPS = { 1, 10, 100 };
    private static final int[] COLUMNS = { 7, 72, 139 };
    private EditBox input;
    private ParallelControllerPayloads.Status displayed;
    private List<NativeWidgetElement> widgets = List.of();
    private UiBounds panel;

    public ParallelControllerScreen(ParallelControllerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, ControllerUiAssembler.Layout.PARALLEL,
                Set.of("title", "maximum", "current", "input", "minus_1", "plus_1", "minus_10", "plus_10", "minus_100", "plus_100"));
    }

    @Override
    UiBindingValue binding(String key) {
        return ControllerUiBindings.parallel(menu.status(), key);
    }

    private boolean editable() {
        var status = menu.status();
        return status != null && status.editable();
    }

    @Override
    void actions(Map<String, Action> actions) {
        for (int step : STEPS) {
            actions.put("parallel.delta_-" + step, new Action(this::editable, () -> change(-step)));
            actions.put("parallel.delta_+" + step, new Action(this::editable, () -> change(step)));
        }
        actions.put("parallel.submit", new Action(this::editable, this::submit));
    }

    @Override
    void mount(ControllerUiAssembler ui, Map<String, Action> actions) {
        var area = ui.place("input", new UiBounds(73, 48, 95, 10));
        var field = IntegerFields.create(font, 0, 0, area.width(), area.height(), Component.translatable("menu.mmcece.parallel.input"));
        var rule = ui.rule("input");
        ui.panel().add(new NativeWidgetElement(rule.layerOr(UiLayer.BEHIND_SLOTS), area, field, this::editable).visibleWhen(rule.visible()));
        for (int index = 0; index < STEPS.length; index++) {
            int step = STEPS[index];
            button(ui, "minus_" + step, "-" + step, COLUMNS[index], 26, actions.get("parallel.delta_-" + step));
            button(ui, "plus_" + step, "+" + step, COLUMNS[index], 60, actions.get("parallel.delta_+" + step));
        }
        label(ui, "title", new UiBounds(4, 4, 168, 10));
        label(ui, "maximum", new UiBounds(6, 16, 164, 10));
        label(ui, "current", new UiBounds(6, 49, 66, 10));
    }

    private void button(ControllerUiAssembler ui, String id, String label, int x, int y, Action action) {
        var area = ui.place(id, new UiBounds(x, y, 30, 20));
        var rule = ui.rule(id);
        var button = Button.builder(Component.literal(label), ignored -> action.invoke()).bounds(0, 0, area.width(), area.height()).build();
        ui.panel().add(new NativeWidgetElement(rule.layerOr(UiLayer.BEHIND_SLOTS), area, button, action.enabled()).visibleWhen(rule.visible()));
    }

    private void label(ControllerUiAssembler ui, String id, UiBounds original) {
        var rule = ui.rule(id);
        ui.panel().add(new CustomDrawElement(rule.layerOr(UiLayer.FOREGROUND), ui.place(id, original), c -> {
            var status = menu.status();
            String key = "menu.mmcece.parallel." + id;
            if (id.equals("title")) {
                drawSettingLabel(c.graphics(), 0, 0, key);
            } else if (status != null) {
                drawSettingLabel(c.graphics(), 0, 0, key, id.equals("maximum") ? status.maximum() : status.value());
            }
        }).visibleWhen(rule.visible()));
    }

    @Override
    void installed(ControllerUiAssembler screen) {
        panel = screen.panel().bounds();
        widgets = screen.panel().children().stream().filter(NativeWidgetElement.class::isInstance).map(NativeWidgetElement.class::cast).toList();
        for (var widget : widgets) {
            addWidget(widget.widget());
            if (widget.widget() instanceof EditBox field) {
                if (input != null && displayed == menu.status()) {
                    field.setValue(input.getValue());
                }
                input = field;
            }
        }
        syncWidgets();
    }

    @Override
    protected void syncUiSlots() {
        super.syncUiSlots();
        syncWidgets();
    }

    private void syncWidgets() {
        var current = menu.status();
        if (current != displayed) {
            displayed = current;
            input.setValue("");
            input.setFocused(false);
        }
        input.setEditable(editable());
        for (var widget : widgets) {
            widget.sync(panel, this::binding);
            if ((!widget.widget().visible || !widget.widget().active) && getFocused() == widget.widget()) {
                setFocused(null);
            }
        }
    }

    private void change(int delta) {
        var status = menu.status();
        menu.requestValue(Math.clamp((long) status.value() + delta, 0, status.maximum()));
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        refreshLayout();
        syncWidgets();
        return IntegerFields.keyPressed(input, key, scanCode, modifiers, this::submit, () -> super.keyPressed(key, scanCode, modifiers));
    }

    private void submit() {
        if (editable()) {
            IntegerFields.read(input).ifPresent(menu::requestValue);
            input.setValue("");
            input.setFocused(false);
        }
    }
}
