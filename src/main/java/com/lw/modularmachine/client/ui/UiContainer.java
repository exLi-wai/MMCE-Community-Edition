package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public abstract class UiContainer extends UiElement {

    private final List<UiElement> children = new ArrayList<>();
    private final List<UiElement> view = Collections.unmodifiableList(children);
    private final boolean clip;

    protected UiContainer(UiLayer layer, UiBounds bounds, boolean clip) {
        super(layer, bounds);
        this.clip = clip;
    }

    public <E extends UiElement> E add(E child) {
        Objects.requireNonNull(child);
        for (UiElement parent = this; parent != null; parent = parent.parent) {
            if (parent == child) {
                throw new IllegalArgumentException("Cyclic UI tree");
            }
        }
        if (child.parent != null) {
            throw new IllegalArgumentException("UI element already mounted");
        }
        child.parent = this;
        children.add(child);
        return child;
    }

    public List<UiElement> children() {
        return view;
    }

    public void clear() {
        invalidateInput();
        children.forEach(child -> child.parent = null);
        children.clear();
    }

    /** Reflow visible children before the root freezes the frame. */
    List<UiElement> layoutChildren(UiBindingSource bindings) {
        for (var child : children()) {
            child.arrange(child.preferred());
        }
        return children();
    }

    boolean paintsContainer() {
        return false;
    }

    final boolean clipped() {
        return clip;
    }

    @Override
    public void draw(UiRenderContext context) {}
}
