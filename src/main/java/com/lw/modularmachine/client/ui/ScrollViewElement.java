package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.screen.LegacyGuiScrollbar;
import com.lw.modularmachine.menu.module.UiBindingSource;

import java.util.List;

/** The viewport scrolls in whole steps so a vanilla slot is never partially interactive. */
public final class ScrollViewElement extends UiContainer {

    static final int TRACK = 5;
    private final int track;
    private final int contentHeight, step;
    private final AbsoluteLayer content;
    private int offset;
    private int grab = -1;

    public ScrollViewElement(UiBounds bounds, int contentHeight, int step) {
        this(bounds, contentHeight, step, true);
    }

    ScrollViewElement(UiBounds bounds, int contentHeight, int step, boolean showTrack) {
        super(UiLayer.FOREGROUND, viewport(bounds, step), true);
        track = showTrack ? TRACK : 0;
        if (contentHeight < 0 || bounds.width() <= track) {
            throw new IllegalArgumentException("Invalid scroll view");
        }
        this.contentHeight = contentHeight;
        this.step = step;
        content = add(new AbsoluteLayer(new UiBounds(0, 0, bounds.width() - track, contentHeight), true));
    }

    private static UiBounds viewport(UiBounds bounds, int step) {
        if (step < 1 || bounds.height() < step) {
            throw new IllegalArgumentException("Viewport must fit a complete row");
        }
        return new UiBounds(bounds.x(), bounds.y(), bounds.width(), bounds.height() / step * step);
    }

    public AbsoluteLayer content() {
        return content;
    }

    public int offset() {
        return offset;
    }

    public int maximum() {
        return Math.max(0, Math.ceilDiv(contentHeight - bounds().height(), step) * step);
    }

    private int thumb() {
        return Math.min(bounds().height(), Math.max(8, bounds().height() * bounds().height() / Math.max(1, contentHeight)));
    }

    private int top() {
        return LegacyGuiScrollbar.thumbOffset(offset / step, maximum() / step, bounds().height(), thumb());
    }

    @Override
    boolean paintsContainer() {
        return true;
    }

    @Override
    List<UiElement> layoutChildren(UiBindingSource bindings) {
        content.arrange(content.preferred().move(0, -offset));
        return children();
    }

    @Override
    public void draw(UiRenderContext context) {
        if (track > 0 && maximum() > 0) {
            int w = bounds().width();
            context.graphics().fill(w - track, 0, w, bounds().height(), 0xFF8B8B8B);
            context.graphics().fill(w - track, top(), w, top() + thumb(), 0xFFEEEEEE);
        }
    }

    @Override
    public void focusChanged(boolean focused) {
        if (!focused) {
            grab = -1;
        }
    }

    @Override
    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        if (maximum() == 0) {
            return false;
        }
        if (event.kind() == UiEvent.Kind.SCROLL && event.dy() != 0) {
            offset = Math.clamp(offset + (event.dy() < 0 ? step : -step), 0, maximum());
            return true;
        }
        if (event.code() != 0) {
            return false;
        }
        if (track > 0 && event.kind() == UiEvent.Kind.PRESS && event.x() >= bounds().width() - track) {
            if (event.y() >= top() && event.y() < top() + thumb()) {
                grab = (int) event.y() - top();
            } else {
                grab = thumb() / 2;
            }
        } else if (event.kind() == UiEvent.Kind.RELEASE && grab >= 0) {
            grab = -1;
            return true;
        } else if (event.kind() != UiEvent.Kind.DRAG || grab < 0) {
            return false;
        }
        int travel = Math.max(1, bounds().height() - thumb());
        double ratio = Math.clamp((event.y() - grab) / travel, 0, 1);
        if (ratio == 1) {
            offset = maximum();
        } else {
            offset = (int) Math.min(maximum(), Math.round(ratio * maximum() / step) * step);
        }
        return true;
    }
}
