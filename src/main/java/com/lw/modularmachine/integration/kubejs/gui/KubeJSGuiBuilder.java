package com.lw.modularmachine.integration.kubejs.gui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.lw.modularmachine.integration.kubejs.gui.GuiPlan.*;

/** One synchronous declaration per target. No script is needed to replay the layout on resize. */
public final class KubeJSGuiBuilder {

    private static final Set<String> MODES = Set.of("AUTO", "TABS", "ABSOLUTE");
    private static final Set<String> LAYERS = Set.of("BACKGROUND", "BEHIND_SLOTS", "FOREGROUND", "OVERLAY");
    private static final Set<String> DIRECTIONS = Set.of("LEFT_TO_RIGHT", "RIGHT_TO_LEFT", "TOP_TO_BOTTOM", "BOTTOM_TO_TOP");
    private final GuiScope scope = new GuiScope();
    private final Set<String> names = new HashSet<>();
    private final List<Region> regions = new ArrayList<>();
    private final List<Rect> exclusions = new ArrayList<>();
    private final List<Element> elements = new ArrayList<>();
    private Rect window;
    private String layout;

    KubeJSGuiBuilder() {}

    public KubeJSGuiBuilder window(Number width, Number height) {
        scope.change(() -> window = rect(0, 0, width, height));
        return this;
    }

    public KubeJSGuiBuilder layout(String mode) {
        scope.change(() -> layout = choice(mode, MODES));
        return this;
    }

    public KubeJSGuiBuilder region(String name, Number x, Number y, Number width, Number height) {
        return region(name, x, y, width, height, 0, true);
    }

    public KubeJSGuiBuilder region(String name, Number x, Number y, Number width, Number height, Number columns) {
        return region(name, x, y, width, height, columns, true);
    }

    public KubeJSGuiBuilder region(String name, Number x, Number y, Number width, Number height, Number columns, boolean visible) {
        return regionWhen(name, x, y, width, height, columns, state -> visible);
    }

    public KubeJSGuiBuilder regionWhen(String name, Number x, Number y, Number width, Number height, Number columns, Predicate<KubeJSGuiState> visible) {
        scope.change(() -> {
            if (regions.size() >= MAX_ELEMENTS || !names.add(key(name))) {
                throw new IllegalArgumentException("Too many regions or duplicate GUI region");
            }
            var bounds = rect(x, y, width, height);
            if (bounds.x() < 0 || bounds.y() < 0) {
                throw new IllegalArgumentException("Regions must be inside their parent");
            }
            regions.add(new Region(name, bounds, integer(columns, 0, 64), Objects.requireNonNull(visible)));
        });
        return this;
    }

    public KubeJSGuiBuilder addExclusion(Number x, Number y, Number width, Number height) {
        scope.change(() -> {
            checkBudget();
            exclusions.add(rect(x, y, width, height));
        });
        return this;
    }

    public Elements at(String layer, Number x, Number y, Number width, Number height) {
        var placement = new Elements();
        scope.change(() -> {
            checkBudget();
            placement.layer = choice(layer, LAYERS);
            placement.bounds = rect(x, y, width, height);
        });
        return placement;
    }

    private void checkBudget() {
        if (elements.size() + exclusions.size() >= MAX_ELEMENTS) {
            throw new IllegalArgumentException("GUI element budget exceeded");
        }
    }

    GuiPlan finish() {
        if (!scope.seal()) {
            throw new IllegalArgumentException("Invalid GUI declaration");
        }
        if (window != null) {
            for (var region : regions) {
                region.bounds().inside(window);
            }
            for (var element : elements) {
                if (!element.floating()) {
                    element.bounds().inside(window);
                }
            }
        }
        return new GuiPlan(window, layout, regions, exclusions, elements);
    }

    void close() {
        scope.close();
        regions.clear();
        exclusions.clear();
        elements.clear();
    }

    /** Placement settings apply to subsequent decorations at this location. */
    public final class Elements {

        private String layer;
        private Rect bounds;
        private boolean floating;
        private Predicate<KubeJSGuiState> visible;

        private Elements() {}

        public Elements floating() {
            scope.change(() -> floating = true);
            return this;
        }

        public Elements visibleWhen(Predicate<KubeJSGuiState> condition) {
            scope.change(() -> visible = Objects.requireNonNull(condition));
            return this;
        }

        private Elements add(Supplier<Paint> paint) {
            scope.change(() -> {
                checkBudget();
                if (!floating && (bounds.x() < 0 || bounds.y() < 0)) {
                    throw new IllegalArgumentException("Negative offsets require floating()");
                }
                elements.add(new Element(layer, bounds, floating, visible, paint.get()));
            });
            return this;
        }

        public Elements text(String value, Number argb, boolean shadow) {
            return add(() -> {
                var label = GuiPlan.text(value);
                return new Text(state -> label, color(argb), shadow);
            });
        }

        public Elements dynamicText(Function<KubeJSGuiState, ?> value, Number argb, boolean shadow) {
            return add(() -> new Text(Objects.requireNonNull(value), color(argb), shadow));
        }

        public Elements gradient(Number from, Number to, boolean horizontal) {
            return add(() -> new Gradient(color(from), color(to), horizontal));
        }

        public Elements texture(String path, Number atlasWidth, Number atlasHeight, Number u, Number v) {
            return animation(path, atlasWidth, atlasHeight, u, v, 1, 0, 0, 1);
        }

        public Elements animation(String path, Number atlasWidth, Number atlasHeight, Number u, Number v, Number frames, Number stepU, Number stepV, Number ticks) {
            return add(() -> animationData(path, atlasWidth, atlasHeight, u, v, frames, stepU, stepV, ticks, null));
        }

        public Elements boundAnimation(String path, Number atlasWidth, Number atlasHeight, Number u, Number v, Number frames, Number stepU, Number stepV, String binding) {
            return add(() -> animationData(path, atlasWidth, atlasHeight, u, v, frames, stepU, stepV, 1, key(binding)));
        }

        private Texture animationData(String path, Number atlasWidth, Number atlasHeight, Number u, Number v, Number frames, Number stepU, Number stepV, Number ticks, String binding) {
            var first = slice(path, atlasWidth, atlasHeight, u, v, bounds.width(), bounds.height(), 0);
            return new Texture(first, integer(frames, 1, 256), integer(stepU, -MAX_EDGE, MAX_EDGE), integer(stepV, -MAX_EDGE, MAX_EDGE), integer(ticks, 1, 1200), binding);
        }

        public Elements nineSlice(String path, Number atlasWidth, Number atlasHeight, Number u, Number v, Number width, Number height, Number border) {
            return add(() -> slice(path, atlasWidth, atlasHeight, u, v, width, height, border));
        }

        public Elements progress(String binding, String direction, Number argb) {
            return add(() -> new Progress(key(binding), choice(direction, DIRECTIONS), color(argb), null));
        }

        public Elements texturedProgress(String binding, String direction, String path, Number atlasWidth, Number atlasHeight, Number u, Number v, Number width, Number height, Number border) {
            return add(() -> new Progress(key(binding), choice(direction, DIRECTIONS), 0, slice(path, atlasWidth, atlasHeight, u, v, width, height, border)));
        }

        public Elements tooltip(String line) {
            return add(() -> {
                var label = GuiPlan.text(line);
                return new Tooltip(state -> label);
            });
        }

        public Elements dynamicTooltip(Function<KubeJSGuiState, ?> line) {
            return add(() -> new Tooltip(Objects.requireNonNull(line)));
        }

        public Elements button(String label, String name) {
            return button(label, name, context -> context.trigger(name));
        }

        public Elements button(String label, String name, Consumer<KubeJSGuiActionContext> click) {
            return add(() -> new Button(GuiPlan.text(label), action(name), Objects.requireNonNull(click)));
        }

        public Elements draw(BiConsumer<KubeJSGuiState, KubeJSGuiCanvas> callback) {
            return add(() -> new Draw(Objects.requireNonNull(callback)));
        }
    }
}
