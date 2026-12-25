package com.lw.modularmachine.api.client.gui;

import java.util.Objects;

/** Progress fill declaration. A null texture uses the supplied solid color. */
public record GuiProgressFill(String binding, Direction direction, int color, GuiNineSlice texture) {

    public enum Direction {
        LEFT_TO_RIGHT,
        RIGHT_TO_LEFT,
        TOP_TO_BOTTOM,
        BOTTOM_TO_TOP
    }

    public GuiProgressFill {
        Objects.requireNonNull(direction);
    }
}
