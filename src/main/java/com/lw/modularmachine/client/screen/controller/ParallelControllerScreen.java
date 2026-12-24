package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.client.screen.IntegerFields;
import com.lw.modularmachine.client.screen.MachineContainerScreen;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class ParallelControllerScreen extends MachineContainerScreen<ParallelControllerMenu> {

    private EditBox input;
    private ParallelControllerPayloads.Status displayed;

    public ParallelControllerScreen(ParallelControllerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, NUMERIC_INPUT_TEXTURE, 166);
    }

    @Override
    protected void init() {
        super.init();
        displayed = null;
        input = addRenderableWidget(
                IntegerFields.create(font, leftPos + 73, topPos + 48, Component.translatable("menu.mmcece.parallel.input")));
        int[] steps = { 1, 10, 100 };
        int[] columns = { 7, 72, 139 };
        for (int index = 0; index < steps.length; index++) {
            int step = steps[index];
            addRenderableWidget(
                    Button.builder(Component.literal("-" + step), button -> change(-step))
                            .bounds(leftPos + columns[index], topPos + 26, 30, 20).build());
            addRenderableWidget(
                    Button.builder(Component.literal("+" + step), button -> change(step))
                            .bounds(leftPos + columns[index], topPos + 60, 30, 20).build());
        }
    }

    private void change(int delta) {
        var status = menu.status();
        if (status != null && status.editable()) {
            menu.requestValue((int) Math.clamp((long) status.value() + delta, 0, status.maximum()));
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        var current = menu.status();
        if (current != null && current != displayed) {
            displayed = current;
            input.setValue("");
            input.setFocused(false);
        }
        input.setEditable(current != null && current.editable());
        for (var child : children()) {
            if (child instanceof Button button) {
                button.active = current != null && current.editable();
            }
        }
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return IntegerFields
                .keyPressed(input, key, scanCode, modifiers, this::submit, () -> super.keyPressed(key, scanCode, modifiers));
    }

    private void submit() {
        IntegerFields.read(input).ifPresent(menu::requestValue);
        input.setValue("");
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        drawSettingLabel(graphics, 4, 4, "menu.mmcece.parallel.title");
        var status = menu.status();
        if (status != null) {
            drawSettingLabel(graphics, 6, 16, "menu.mmcece.parallel.maximum", status.maximum());
            drawSettingLabel(graphics, 6, 49, "menu.mmcece.parallel.current", status.value());
        }
    }
}
