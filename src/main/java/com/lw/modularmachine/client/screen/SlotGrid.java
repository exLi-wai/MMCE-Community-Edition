package com.lw.modularmachine.client.screen;

import net.minecraft.client.gui.navigation.ScreenRectangle;

import java.util.Objects;

/** Internal local content rectangles of a row-major grid of inventory slots. */
public record SlotGrid(int x, int y, int columns, int rows) {

    private static final int PITCH = 18;
    private static final int CONTENT = 16;

    public ScreenRectangle cellBounds(int index) {
        Objects.checkIndex(index, columns * rows);
        return new ScreenRectangle(x + index % columns * PITCH, y + index / columns * PITCH, CONTENT, CONTENT);
    }

    public int indexAt(double localX, double localY) {
        double dx = localX - x;
        double dy = localY - y;
        if (dx < 0 || dx >= columns * PITCH || dy < 0 || dy >= rows * PITCH || dx % PITCH >= CONTENT || dy % PITCH >= CONTENT) {
            return -1;
        }
        return (int) dy / PITCH * columns + (int) dx / PITCH;
    }
}
