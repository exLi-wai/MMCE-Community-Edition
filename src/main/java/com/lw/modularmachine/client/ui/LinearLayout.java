package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;

import java.util.List;

/** Integer main-axis packing with cross-axis alignment. Zero extents request content size. */
public abstract class LinearLayout extends UiContainer {

    public enum Align {
        START,
        CENTER,
        END,
        STRETCH
    }

    private final boolean row;
    private final int gap;
    private final int padding;
    private final Align alignment;

    protected LinearLayout(UiBounds area, int gap, int padding, Align alignment, boolean row) {
        super(UiLayer.BACKGROUND, area, false);
        if (gap < 0 || padding < 0) {
            throw new IllegalArgumentException("Invalid spacing");
        }
        this.gap = gap;
        this.padding = padding;
        this.alignment = alignment;
        this.row = row;
    }

    private int main(UiBounds area) {
        return row ? area.width() : area.height();
    }

    private int cross(UiBounds area) {
        return row ? area.height() : area.width();
    }

    private UiBounds measure(List<UiElement> children) {
        int length = Math.max(0, children.size() - 1) * gap;
        int breadth = 0;
        for (var child : children) {
            var size = child.preferred();
            length += main(size);
            breadth = Math.max(breadth, cross(size));
        }
        var requested = super.preferred();
        int contentWidth, contentHeight;
        if (row) {
            contentWidth = length;
            contentHeight = breadth;
        } else {
            contentWidth = breadth;
            contentHeight = length;
        }
        int width = requested.width() == 0 ? contentWidth + padding * 2 : requested.width();
        int height = requested.height() == 0 ? contentHeight + padding * 2 : requested.height();

        return new UiBounds(requested.x(), requested.y(), width, height);
    }

    @Override
    public UiBounds preferred() {
        return measure(children());
    }

    @Override
    List<UiElement> layoutChildren(UiBindingSource bindings) {
        var visible = children().stream().filter(child -> child.visible(bindings)).toList();
        int cursor = padding;
        int available = Math.max(0, cross(bounds()) - 2 * padding);
        for (var child : visible) {
            var size = child.preferred();
            int length = main(size);
            int breadth = alignment == Align.STRETCH ? available : cross(size);
            int offset = padding + switch (alignment) {
                case START, STRETCH -> 0;
                case CENTER -> (available - breadth) / 2;
                case END -> available - breadth;
            };
            if (row) {
                child.arrange(new UiBounds(cursor, offset, length, breadth));
            } else {
                child.arrange(new UiBounds(offset, cursor, breadth, length));
            }
            cursor += length + gap;
        }
        return visible;
    }
}
