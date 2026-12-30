package com.lw.modularmachine.client.screen;

import net.minecraft.client.gui.navigation.ScreenRectangle;

import java.util.Objects;

/** Row-major slots. The origin is the first content pixel, in the caller's coordinate space. */
public record SlotGrid(int x, int y, int columns, int rows) {

    public static final int PITCH = 18;
    public static final int INSET = 1;
    private static final int CONTENT = PITCH - 2 * INSET;

    public SlotGrid {
        if (columns <= 0 || rows < 0 || (long) columns * rows > Integer.MAX_VALUE || columns > Integer.MAX_VALUE / PITCH || rows > Integer.MAX_VALUE / PITCH) {
            throw new IllegalArgumentException("Invalid slot grid dimensions");
        }
    }

    public static SlotGrid fromFrame(int left, int top, int columns, int rows) {
        return new SlotGrid(left + INSET, top + INSET, columns, rows);
    }

    public static SlotGrid forCount(int columns, int count) {
        if (columns <= 0 || count < 0) {
            throw new IllegalArgumentException("Invalid slot count or columns");
        }
        return fromFrame(0, 0, columns, Math.ceilDiv(count, columns));
    }

    public static int fitting(int pixels) {
        return Math.max(0, pixels / PITCH);
    }

    public SlotGrid requireFits(int width, int height) {
        if (width() > width || height() > height) {
            throw new IllegalArgumentException("Slot grid exceeds available area");
        }
        return this;
    }

    public int width() {
        return columns * PITCH;
    }

    public int height() {
        return rows * PITCH;
    }

    public int capacity() {
        return columns * rows;
    }

    public ScreenRectangle contentBounds(int index) {
        Objects.checkIndex(index, capacity());
        return new ScreenRectangle(x + index % columns * PITCH, y + index / columns * PITCH, CONTENT, CONTENT);
    }

    public ScreenRectangle frameBounds(int index) {
        var content = contentBounds(index);
        return new ScreenRectangle(content.left() - INSET, content.top() - INSET, PITCH, PITCH);
    }

    /** The two pixels between adjacent icons are never item or viewer targets. */
    public int contentAt(double localX, double localY, int count) {
        int index = frameAt(localX, localY, count);
        if (index < 0) {
            return -1;
        }
        var content = contentBounds(index);

        boolean insideColumn = localX >= content.left() && localX < content.right();
        if (!insideColumn) {
            return -1;
        }
        boolean insideRow = localY >= content.top() && localY < content.bottom();

        return insideRow ? index : -1;
    }

    /** Includes both border pixels. Count is the number of populated cells in this view. */
    public int frameAt(double localX, double localY, int count) {
        double dx = localX - (x - INSET);
        double dy = localY - (y - INSET);
        if (!(dx >= 0 && dx < width() && dy >= 0 && dy < height())) {
            return -1;
        }
        int index = (int) dy / PITCH * columns + (int) dx / PITCH;

        return index < count ? index : -1;
    }

    /** Half-open range of rows touching the vertical clip. Partially clipped slots still need painting. */
    public Range visible(int top, int bottom, int count) {
        if (bottom <= top) {
            return new Range(0, 0);
        }
        int origin = y - INSET;
        int first = Math.clamp((long) top - origin, 0, height()) / PITCH;
        int end = Math.ceilDiv(Math.clamp((long) bottom - origin, 0, height()), PITCH);
        int limit = Math.clamp(count, 0, capacity());
        int start = Math.min(limit, first * columns);

        return new Range(start, Math.clamp(end * columns, start, limit));
    }

    public Range page(int page, int count) {
        return window((long) page * capacity(), count);
    }

    public Range fromRow(int row, int count) {
        return window((long) row * columns, count);
    }

    private Range window(long offset, int count) {
        if (offset < 0 || offset >= count) {
            return new Range(0, 0);
        }
        return new Range((int) offset, (int) Math.min(count, offset + capacity()));
    }

    public record Range(int start, int end) {

        public int size() {
            return end - start;
        }

        public int index(int cell) {
            if (cell < 0 || cell >= size()) {
                return -1;
            }

            return start + cell;
        }
    }
}
