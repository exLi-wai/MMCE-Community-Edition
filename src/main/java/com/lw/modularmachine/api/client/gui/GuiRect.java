package com.lw.modularmachine.api.client.gui;

/** Positive, half-open rectangle in GUI pixels. Floating controls may have negative offsets. */
public record GuiRect(int x, int y, int width, int height) {

    public GuiRect {
        if (x < -4096 || y < -4096 || x > 4096 || y > 4096 || width < 1 || height < 1 || width > 4096 || height > 4096) {
            throw new IllegalArgumentException("Invalid GUI rectangle");
        }
    }
}
