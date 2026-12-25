package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;

import java.util.Objects;

public abstract class UiElement {

    UiContainer parent;
    private final UiLayer layer;
    private final UiBounds preferred;
    private UiBounds bounds;
    UiRoot root;
    private UiBindingPredicate visible = UiBindingPredicate.ALWAYS;
    private boolean modal;
    private boolean floating;

    protected UiElement(UiLayer layer, UiBounds bounds) {
        this.layer = Objects.requireNonNull(layer);
        this.bounds = Objects.requireNonNull(bounds);
        this.preferred = bounds;
    }

    public UiLayer layer() {
        return layer;
    }

    public UiBounds preferred() {
        return preferred;
    }

    final void arrange(UiBounds area) {
        bounds = Objects.requireNonNull(area);
    }

    protected final void invalidateInput() {
        if (root != null) {
            root.invalidate(this);
        }
    }

    UiBounds placement(UiBindingSource bindings) {
        return bounds();
    }

    public UiBounds bounds() {
        return bounds;
    }

    public UiElement visibleWhen(UiBindingPredicate condition) {
        visible = Objects.requireNonNull(condition);
        return this;
    }

    /** A full-screen input shield with exclusions supplied by its movable child. */
    public UiElement modalOnly() {
        modal = true;
        return this;
    }

    public UiElement floating(boolean blockOutside) {
        floating = true;
        modal = blockOutside;
        return this;
    }

    final boolean visible(UiBindingSource bindings) {
        return visible.test(bindings);
    }

    final boolean modal() {
        return modal;
    }

    public final boolean floating() {
        return floating;
    }

    public abstract void draw(UiRenderContext context);

    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        return false;
    }

    public void focusChanged(boolean focused) {}
}
