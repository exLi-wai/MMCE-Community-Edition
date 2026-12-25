package com.lw.modularmachine.client.ui;

import net.minecraft.client.gui.navigation.ScreenRectangle;

/** Half-open GUI pixels. Children are positioned relative to their parent. */
public record UiBounds(int x, int y, int width, int height) {

    public UiBounds {
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException("Negative UI size");
        }
    }

    public UiBounds move(int dx, int dy) {
        return new UiBounds(x + dx, y + dy, width, height);
    }

    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
    }

    public UiBounds requireInside(int parentWidth, int parentHeight) {
        if (x < 0 || y < 0 || width <= 0 || height <= 0 || x > parentWidth - width || y > parentHeight - height) {
            throw new IllegalArgumentException("UI bounds outside parent: " + this);
        }
        return this;
    }

    public UiBounds intersect(UiBounds other) {
        int left = Math.max(x, other.x);
        int top = Math.max(y, other.y);
        return new UiBounds(left, top, Math.max(0, Math.min(x + width, other.x + other.width) - left),
                Math.max(0, Math.min(y + height, other.y + other.height) - top));
    }

    public ScreenRectangle rectangle() {
        return new ScreenRectangle(x, y, width, height);
    }
}
