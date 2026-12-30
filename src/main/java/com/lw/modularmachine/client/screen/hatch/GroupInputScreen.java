package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.client.screen.AuxiliaryScreen;
import com.lw.modularmachine.client.screen.IntegerFields;
import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Original 176x166 group configuration layout and shared legacy texture. */
public final class GroupInputScreen extends AuxiliaryScreen<GroupInputMenu> {

    private EditBox input;
    private Button toggle;
    private GroupInputPayloads.Status displayed;

    public GroupInputScreen(GroupInputMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, NUMERIC_INPUT_TEXTURE, 166, GroupInputMenu.DEFAULT_TEMPLATE);
    }

    @Override
    protected Set<String> controls() {
        return Set.of("title", "tooltip", "value", "input", "toggle", "back");
    }

    @Override
    protected UiBindingValue binding(String key) {
        var status = menu.status();
        if (status == null) {
            return "group.ready".equals(key) ? new UiBindingValue.BooleanValue(false) : UiBindingValue.EMPTY;
        }
        return switch (key) {
            case "group.ready" -> new UiBindingValue.BooleanValue(true);
            case "group.editable" -> new UiBindingValue.BooleanValue(status.editable());
            case "group.id" -> new UiBindingValue.LongValue(status.group());
            case "group.preferred" -> new UiBindingValue.LongValue(status.preferredGroup());
            case "group.enabled" -> new UiBindingValue.BooleanValue(status.group() > 0);
            case "group.is_default" -> new UiBindingValue.BooleanValue(status.group() == InputGroup.SHARED);
            default -> UiBindingValue.EMPTY;
        };
    }

    private boolean editable() {
        return menu.status() != null && menu.status().editable();
    }

    private boolean canChange() {
        return editable() && menu.status().group() > 0;
    }

    @Override
    protected Map<String, Action> actions() {
        var actions = new HashMap<String, Action>();
        actions.put("group.toggle", new Action(this::editable, this::toggle));
        actions.put("group.submit", new Action(this::canChange, this::submit));
        actions.put("group.clear", new Action(this::canChange, () -> menu.requestGroup(InputGroup.SHARED)));
        IntegerFields.registerSteps(actions, "group", this::canChange, this::change);
        actions.put("group.back", new Action(() -> minecraft != null && minecraft.gameMode != null,
                () -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 0)));
        return actions;
    }

    private void change(int delta) {
        int group = menu.status().group();
        int next = Math.clamp((long) group + delta, 1, Integer.MAX_VALUE);
        if (next != group) {
            menu.requestGroup(next);
        }
    }

    @Override
    protected void mount(ContainerUiAssembler ui, SlotPlan plan, Map<String, Action> actions) {
        var window = ui.panel().bounds();
        // Give template buttons first refusal. A single click must never submit a draft and also send a step.
        ui.panel().add(new CustomDrawElement(UiLayer.BACKGROUND, new UiBounds(-window.x(), -window.y(), width, height), c -> {}, (event, source, host) -> {
            if (event.kind() == UiEvent.Kind.PRESS && event.code() == 0 && input.isFocused() && !input.isMouseOver(event.x(), event.y()) && !toggle.isMouseOver(event.x(), event.y())) {
                submit();
            }
            return false;
        }));
        IntegerFields.mount(ui, font, Component.translatable("menu.mmcece.group.value"), this::canChange);
        ui.button("toggle", Component.empty(), ui.place("toggle", new UiBounds(119, 60, 50, 20)), actions.get("group.toggle"));
        UiBounds back;
        if (ui.rule("back").bounds() == null) {
            back = new UiBounds(window.width(), 4, 40, 20);
        } else {
            back = ui.place("back", null);
        }
        ui.button("back", Component.translatable("gui.back"), back, actions.get("group.back"));
        if (back.x() >= window.width()) {
            var rect = back.move(window.x(), window.y()).rectangle();
            ui.root().exclude(() -> ui.rule("back").visible().test(this::binding) ? rect : null);
        }
        label(ui, "title", new UiBounds(4, 4, 168, 10));
        label(ui, "tooltip", new UiBounds(6, 24, 164, 10));
        label(ui, "value", new UiBounds(6, 49, 66, 10));
    }

    private void label(ContainerUiAssembler ui, String id, UiBounds original) {
        ui.draw(id, original, UiLayer.FOREGROUND, c -> drawSettingLabel(c.graphics(), 0, 0, "menu.mmcece.group." + id));
    }

    @Override
    protected void installed(ContainerUiAssembler ui) {
        input = IntegerFields.installed(ui, input, displayed == menu.status());
        toggle = ui.widget("toggle", Button.class);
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
            input.setValue(current == null ? "" : Integer.toString(current.preferredGroup()));
            input.setFocused(false);
        }
        input.setEditable(canChange());
        boolean grouped = current != null && current.group() > 0;
        String key = grouped ? "menu.mmcece.group.disable" : "menu.mmcece.group.enable";
        toggle.setMessage(Component.translatable(key));
    }

    private void toggle() {
        var status = menu.status();
        if (status != null && status.editable()) {
            menu.requestGroup(status.group() > 0 ? InputGroup.SHARED : status.preferredGroup());
        }
    }

    private void submit() {
        var status = menu.status();
        if (status == null || !status.editable() || status.group() < 0) {
            return;
        }
        int value = IntegerFields.read(input).orElse(0);
        if (value > 0 && value != status.group()) {
            menu.requestGroup(value);
            return;
        }
        input.setValue(Integer.toString(status.preferredGroup()));
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        refreshLayout();
        syncWidgets();
        syncStatus();
        return IntegerFields
                .keyPressed(input, key, scanCode, modifiers, this::submit, () -> super.keyPressed(key, scanCode, modifiers));
    }
}
