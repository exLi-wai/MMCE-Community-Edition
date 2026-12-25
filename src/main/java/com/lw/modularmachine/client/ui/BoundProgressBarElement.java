package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.util.client.gui.GuiTextures;

public final class BoundProgressBarElement extends UiElement {

    public enum Direction {
        LEFT_TO_RIGHT,
        RIGHT_TO_LEFT,
        BOTTOM_TO_TOP,
        TOP_TO_BOTTOM
    }

    private final String key;
    private final Direction direction;
    private final int color;
    private final GuiTextures.NineSlice empty;
    private final GuiTextures.NineSlice texture;

    public BoundProgressBarElement(UiLayer layer, UiBounds bounds, String key, Direction direction, int color) {
        this(layer, bounds, key, direction, color, null, null);
    }

    public BoundProgressBarElement(UiLayer layer, UiBounds bounds, String key, Direction direction, GuiTextures.Atlas atlas, int u, int v) {
        this(layer, bounds, key, direction, 0, null, new GuiTextures.NineSlice(atlas.texture(), u, v, bounds.width(), bounds.height(), atlas.width(), atlas.height(), 0));
    }

    public BoundProgressBarElement(UiLayer layer, UiBounds bounds, String key, Direction direction, int color, GuiTextures.NineSlice empty, GuiTextures.NineSlice texture) {
        super(layer, bounds);
        this.key = key;
        this.direction = direction;
        this.color = color;
        this.empty = empty;
        this.texture = texture;
    }

    public UiBounds fill(double fraction) {
        double ratio = Double.isFinite(fraction) ? Math.clamp(fraction, 0, 1) : 0;
        int width = bounds().width(), height = bounds().height();
        int w = (int) (width * ratio), h = (int) (height * ratio);
        return switch (direction) {
            case LEFT_TO_RIGHT -> new UiBounds(0, 0, w, height);
            case RIGHT_TO_LEFT -> new UiBounds(width - w, 0, w, height);
            case BOTTOM_TO_TOP -> new UiBounds(0, height - h, width, h);
            case TOP_TO_BOTTOM -> new UiBounds(0, 0, width, h);
        };
    }

    @Override
    public void draw(UiRenderContext context) {
        if (empty != null) {
            GuiTextures.blitNineSlice(context.graphics(), empty, 0, 0, bounds().width(), bounds().height());
        }
        UiBounds area = fill(context.bindings().ratio(key));
        if (area.width() == 0 || area.height() == 0) {
            return;
        }
        if (texture == null) {
            context.graphics().fill(area.x(), area.y(), area.x() + area.width(), area.y() + area.height(), color);
        } else {
            context.clipped(area, () -> GuiTextures.blitNineSlice(context.graphics(), texture, 0, 0, bounds().width(), bounds().height()));
        }
    }
}
