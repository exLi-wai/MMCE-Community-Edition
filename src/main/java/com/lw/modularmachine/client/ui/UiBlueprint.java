package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.ui.template.UiStyle;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/** A reusable recipe for one screen. Every application mounts fresh elements. */
public record UiBlueprint(Map<String, Rule> rules, Function<UiBounds, UiElement> background, Consumer<AbsoluteLayer> decorate, UiBounds window, UiStyle style) {

    public static final UiBlueprint DEFAULT = new UiBlueprint(Map.of(), null, panel -> {});
    private static final Rule UNCHANGED = new Rule(null, 0, UiBindingPredicate.ALWAYS);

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
        this(rules, background, decorate, null, UiStyle.DEFAULT);
    }

    public UiBlueprint {
        rules = Map.copyOf(rules);
        Objects.requireNonNull(decorate);
        Objects.requireNonNull(style);
    }

    public UiBounds sizeOr(UiBounds defaults) {
        return window == null ? defaults : window;
    }

    public UiBlueprint atlas(GuiTextures.Atlas atlas, int u, int v) {
        return new UiBlueprint(rules, area -> new TextureRegionElement(UiLayer.BACKGROUND, area, atlas, u, v), decorate, window, style);
    }

    public UiBlueprint nineSlice(GuiTextures.NineSlice slice) {
        return new UiBlueprint(rules, area -> new NineSliceElement(UiLayer.BACKGROUND, area, slice), decorate, window, style);
    }

    public Rule rule(String id) {
        return rules.getOrDefault(id, UNCHANGED);
    }
}
