package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;

import java.util.List;

public final class GridLayout extends UiContainer {

    private final int columns, cellWidth, cellHeight, gap;

    public GridLayout(int x, int y, int columns, int cellWidth, int cellHeight, int gap) {
        super(UiLayer.BACKGROUND, new UiBounds(x, y, 0, 0), false);
        if (columns <= 0 || cellWidth <= 0 || cellHeight <= 0 || gap < 0) {
            throw new IllegalArgumentException("Invalid grid dimensions");
        }
        this.columns = columns;
        this.cellWidth = cellWidth;
        this.cellHeight = cellHeight;
        this.gap = gap;
    }

    @Override
    public UiBounds preferred() {
        int rows = Math.ceilDiv(children().size(), columns);
        return new UiBounds(super.preferred().x(), super.preferred().y(), columns * (cellWidth + gap) - gap, Math.max(0, rows * (cellHeight + gap) - gap));
    }

    @Override
    List<UiElement> layoutChildren(UiBindingSource bindings) {
        int index = 0;
        for (var child : children()) {
            if (child.visible(bindings)) {
                child.arrange(new UiBounds(index % columns * (cellWidth + gap), index / columns * (cellHeight + gap), cellWidth, cellHeight));
                index++;
            }
        }
        return children();
    }
}
