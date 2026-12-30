package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.template.UiControls.Action;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Internal integer input shared by machine screens. */
public final class IntegerFields {

    public static final List<Integer> STEPS = List.of(1, 10, 100);

    private IntegerFields() {}

    public static void mount(ContainerUiAssembler ui, Font font, Component label, BooleanSupplier editable) {
        var area = ui.place("input", new UiBounds(73, 48, 95, 10));
        ui.widget("input", area, create(font, 0, 0, area.width(), area.height(), label), editable);
    }

    public static EditBox installed(ContainerUiAssembler ui, EditBox previous, boolean keepDraft) {
        var field = ui.widget("input", EditBox.class);
        if (previous != null && keepDraft) {
            field.setValue(previous.getValue());
        }
        return field;
    }

    public static void registerSteps(Map<String, Action> actions, String prefix, BooleanSupplier enabled, IntConsumer change) {
        for (int step : STEPS) {
            actions.put(prefix + ".delta_-" + step, new Action(enabled, () -> change.accept(-step)));
            actions.put(prefix + ".delta_+" + step, new Action(enabled, () -> change.accept(step)));
        }
    }

    public static EditBox create(Font font, int x, int y, Component label) {
        return create(font, x, y, 95, 10, label);
    }

    public static EditBox create(Font font, int x, int y, int width, int height, Component label) {
        var field = new EditBox(font, x, y, width, height, label);
        field.setMaxLength(10);
        field.setFilter(value -> value.matches("[0-9]*"));
        return field;
    }

    public static OptionalInt read(EditBox field) {
        try {
            return OptionalInt.of(Integer.parseInt(field.getValue()));
        } catch (NumberFormatException invalidDraft) {
            return OptionalInt.empty();
        }
    }

    public static boolean keyPressed(EditBox field, int key, int scanCode, int modifiers, Runnable submit, BooleanSupplier screenKey) {
        if (!field.isFocused() || key == GLFW.GLFW_KEY_ESCAPE) {
            return screenKey.getAsBoolean();
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            submit.run();
            field.setFocused(false);
            return true;
        }
        return field.keyPressed(key, scanCode, modifiers);
    }
}
