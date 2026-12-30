package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.client.screen.IntegerFields;
import com.lw.modularmachine.client.ui.ControllerUiAssembler;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.Map;
import java.util.Set;

public final class ParallelControllerScreen extends ControllerScreen<ParallelControllerMenu> {

    private static final int[] COLUMNS = { 7, 72, 139 };
    private EditBox input;
    private ParallelControllerPayloads.Status displayed;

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
        IntegerFields.registerSteps(actions, "parallel", this::editable, this::change);
        actions.put("parallel.submit", new Action(this::editable, this::submit));
    }

    @Override
    void mount(ControllerUiAssembler ui, Map<String, Action> actions) {
        IntegerFields.mount(ui, font, Component.translatable("menu.mmcece.parallel.input"), this::editable);
        for (int index = 0; index < IntegerFields.STEPS.size(); index++) {
            int step = IntegerFields.STEPS.get(index);
            stepButton(ui, actions, COLUMNS[index], -step);
            stepButton(ui, actions, COLUMNS[index], step);
        }
        label(ui, "title", new UiBounds(4, 4, 168, 10));
        label(ui, "maximum", new UiBounds(6, 16, 164, 10));
        label(ui, "current", new UiBounds(6, 49, 66, 10));
    }

    private void stepButton(ControllerUiAssembler ui, Map<String, Action> actions, int x, int delta) {
        String id, label;
        int y;
        if (delta < 0) {
            id = "minus_" + Math.abs(delta);
            label = Integer.toString(delta);
            y = 26;
        } else {
            id = "plus_" + Math.abs(delta);
            label = "+" + delta;
            y = 60;
        }
        var area = ui.place(id, new UiBounds(x, y, 30, 20));
        ui.button(id, Component.literal(label), area, actions.get("parallel.delta_" + label));
    }

    private void label(ControllerUiAssembler ui, String id, UiBounds original) {
        ui.draw(id, original, UiLayer.FOREGROUND, c -> {
            var status = menu.status();
            String key = "menu.mmcece.parallel." + id;
            if (id.equals("title")) {
                drawSettingLabel(c.graphics(), 0, 0, key);
            } else if (status != null) {
                drawSettingLabel(c.graphics(), 0, 0, key, id.equals("maximum") ? status.maximum() : status.value());
            }
        });
    }

    @Override
    void installed(ControllerUiAssembler screen) {
        input = IntegerFields.installed(screen, input, displayed == menu.status());
        syncStatus();
    }

    @Override
    protected void syncUiSlots() {
        super.syncUiSlots();
        syncStatus();
    }

    private void syncStatus() {
        var current = menu.status();
        if (current != displayed) {
            displayed = current;
            input.setValue("");
            input.setFocused(false);
        }
        input.setEditable(editable());
    }

    private void change(int delta) {
        var status = menu.status();
        menu.requestValue(Math.clamp((long) status.value() + delta, 0, status.maximum()));
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        refreshLayout();
        syncWidgets();
        syncStatus();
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
