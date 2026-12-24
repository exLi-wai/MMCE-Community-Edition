package com.lw.modularmachine.client.screen;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import org.lwjgl.glfw.GLFW;

import java.util.OptionalInt;
import java.util.function.BooleanSupplier;

/** Internal integer input shared by machine screens. */
public final class IntegerFields {

    private IntegerFields() {}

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
