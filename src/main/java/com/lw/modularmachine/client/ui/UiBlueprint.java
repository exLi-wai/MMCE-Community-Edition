package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.ui.template.UiStyle;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/** A reusable recipe for one screen. Every application mounts fresh elements. */
public record UiBlueprint(Map<String, Rule> rules, Function<UiBounds, UiElement> background, Consumer<AbsoluteLayer> decorate, UiBounds window, UiStyle style, Layout layout) {

    public static final UiBlueprint DEFAULT = new UiBlueprint(Map.of(), null, panel -> {});
    private static final Rule UNCHANGED = new Rule(null, 0, UiBindingPredicate.ALWAYS);

    public enum Layout {
        AUTO,
        TABS,
        ABSOLUTE
    }

    public enum Align {
        START,
        CENTER,
        END
    }

    public record Rule(UiBounds bounds, int order, UiBindingPredicate visible, int columns, Align align, UiLayer layer) {

        public Rule(UiBounds bounds, int order, UiBindingPredicate visible) {
            this(bounds, order, visible, 0, Align.START, null);
        }

        public Rule {
            Objects.requireNonNull(visible);
            Objects.requireNonNull(align);
        }

        public UiBounds place(UiBounds fallback, int parentWidth, int padding) {
            if (bounds == null) {
                return fallback;
            }
            int x = switch (align) {
                case START -> padding + bounds.x();
                case CENTER -> (parentWidth - bounds.width()) / 2 + bounds.x();
                case END -> parentWidth - padding - bounds.width() - bounds.x();
            };
            return new UiBounds(x, padding + bounds.y(), bounds.width(), bounds.height());
        }

        public UiLayer layerOr(UiLayer fallback) {
            return layer == null ? fallback : layer;
        }
    }

    public UiBlueprint(Map<String, Rule> rules, Function<UiBounds, UiElement> background, Consumer<AbsoluteLayer> decorate) {
        this(rules, background, decorate, null, UiStyle.DEFAULT, Layout.AUTO);
    }

    public UiBlueprint(Map<String, Rule> rules, Function<UiBounds, UiElement> background, Consumer<AbsoluteLayer> decorate, UiBounds window, UiStyle style) {
        this(rules, background, decorate, window, style, Layout.AUTO);
    }

    public UiBlueprint {
        rules = Map.copyOf(rules);
        Objects.requireNonNull(decorate);
        Objects.requireNonNull(style);
        Objects.requireNonNull(layout);
    }

    public UiBounds sizeOr(UiBounds defaults) {
        return window == null ? defaults : window;
    }

    void mountBackground(AbsoluteLayer panel, UiBounds window) {
        if (background != null) {
            panel.add(background.apply(window));
        } else {
            // A bevel at native pixel size, without any pre-painted slots or scaled atlas regions.
            panel.add(new CustomDrawElement(UiLayer.BACKGROUND, window, c -> {
                int w = window.width(), h = window.height();
                c.graphics().fill(0, 0, w, h, 0xFF101010);
                c.graphics().fill(1, 1, w - 1, h - 1, 0xFF555555);
                c.graphics().fill(1, 1, w - 3, h - 3, 0xFFFFFFFF);
                c.graphics().fill(3, 3, w - 3, h - 3, 0xFFC6C6C6);
            }));
        }
    }

    public UiBlueprint atlas(GuiTextures.Atlas atlas, int u, int v) {
        return new UiBlueprint(rules, area -> new TextureRegionElement(UiLayer.BACKGROUND, area, atlas, u, v), decorate, window, style, layout);
    }

    public UiBlueprint nineSlice(GuiTextures.NineSlice slice) {
        return new UiBlueprint(rules, area -> new NineSliceElement(UiLayer.BACKGROUND, area, slice), decorate, window, style, layout);
    }

    public Rule rule(String id) {
        return rules.getOrDefault(id, UNCHANGED);
    }
}
