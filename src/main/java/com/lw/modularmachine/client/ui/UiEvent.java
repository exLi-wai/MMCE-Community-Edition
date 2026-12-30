package com.lw.modularmachine.client.ui;

import net.minecraft.client.gui.components.events.GuiEventListener;

/** Mouse positions are local. Code is a button, key or UTF-16 character as appropriate. */
public record UiEvent(Kind kind, double x, double y, int code, double dx, double dy, int scanCode, int modifiers) {

    public enum Kind {
        PRESS,
        RELEASE,
        DRAG,
        SCROLL,
        KEY_PRESS,
        KEY_RELEASE,
        CHAR
    }

    public static UiEvent mouse(Kind kind, double x, double y, int button, double dx, double dy) {
        return new UiEvent(kind, x, y, button, dx, dy, 0, 0);
    }

    public static UiEvent key(Kind kind, int code, int scanCode, int modifiers) {
        return new UiEvent(kind, 0, 0, code, 0, 0, scanCode, modifiers);
    }

    /** The listener receives coordinates in its own space, including captured events outside its bounds. */
    public boolean dispatchTo(GuiEventListener listener) {
        return switch (kind) {
            case PRESS -> listener.mouseClicked(x, y, code);
            case RELEASE -> listener.mouseReleased(x, y, code);
            case DRAG -> listener.mouseDragged(x, y, code, dx, dy);
            case SCROLL -> listener.mouseScrolled(x, y, dx, dy);
            case KEY_PRESS -> listener.keyPressed(code, scanCode, modifiers);
            case KEY_RELEASE -> listener.keyReleased(code, scanCode, modifiers);
            case CHAR -> listener.charTyped((char) code, modifiers);
        };
    }

    boolean keyboard() {
        return kind == Kind.KEY_PRESS || kind == Kind.KEY_RELEASE || kind == Kind.CHAR;
    }

    UiEvent local(UiBounds bounds) {
        return keyboard() ? this : mouse(kind, x - bounds.x(), y - bounds.y(), code, dx, dy);
    }
}
