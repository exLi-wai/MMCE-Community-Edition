package com.lw.modularmachine.integration.kubejs.gui;

import com.lw.modularmachine.integration.kubejs.KubeJSNumbers;
import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Immutable script data. Only the client installer translates this vocabulary to the Java GUI API. */
record GuiPlan(Rect window, String layout, List<Region> regions, List<Rect> exclusions, List<Element> elements) {

    static final int MAX_ELEMENTS = 128;
    static final int MAX_EDGE = 4096;
    private static final Pattern KEY = Pattern.compile("[a-zA-Z0-9_-]+(?:\\.[a-zA-Z0-9_-]+)*");
    private static final Pattern POSITIVE_STEP = Pattern.compile("(?:parallel|group)\\.delta_\\+(?:1|10|100)");

    GuiPlan {
        regions = List.copyOf(regions);
        exclusions = List.copyOf(exclusions);
        elements = List.copyOf(elements);
    }

    record Rect(int x, int y, int width, int height) {

        Rect {
            if (width < 1 || width > MAX_EDGE || height < 1 || height > MAX_EDGE || x < -MAX_EDGE || y < -MAX_EDGE || x > MAX_EDGE - width || y > MAX_EDGE - height) {
                throw new IllegalArgumentException("Invalid GUI bounds");
            }
        }

        void inside(Rect parent) {
            if (x < 0 || y < 0 || x > parent.width - width || y > parent.height - height) {
                throw new IllegalArgumentException("GUI command outside its area");
            }
        }
    }

    record Region(String name, Rect bounds, int columns, Predicate<KubeJSGuiState> visible) {}

    record Element(String layer, Rect bounds, boolean floating, Predicate<KubeJSGuiState> visible, Paint paint) {}

    sealed interface Paint {}

    record Text(Function<KubeJSGuiState, ?> value, int color, boolean shadow) implements Paint {}

    record Gradient(int from, int to, boolean horizontal) implements Paint {}

    record Texture(Slice first, int count, int stepU, int stepV, int ticks, String binding) implements Paint {

        Texture {
            var area = first.source();
            new Rect(area.x + (count - 1) * stepU, area.y + (count - 1) * stepV, area.width, area.height).inside(first.atlas());
        }
    }

    record Slice(ResourceLocation id, Rect atlas, Rect source, int border) implements Paint {

        Slice {
            source.inside(atlas);
            if (border < 0 || border * 2 >= source.width || border * 2 >= source.height) {
                throw new IllegalArgumentException("Invalid nine-slice border");
            }
        }
    }

    record Progress(String binding, String direction, int color, Slice texture) implements Paint {}

    record Tooltip(Function<KubeJSGuiState, ?> line) implements Paint {}

    record Button(String label, String action, Consumer<KubeJSGuiActionContext> click) implements Paint {}

    record Draw(BiConsumer<KubeJSGuiState, KubeJSGuiCanvas> callback) implements Paint {}

    static Rect rect(Number x, Number y, Number w, Number h) {
        return new Rect(integer(x, -MAX_EDGE, MAX_EDGE), integer(y, -MAX_EDGE, MAX_EDGE), integer(w, 1, MAX_EDGE), integer(h, 1, MAX_EDGE));
    }

    static int integer(Number value, int min, int max) {
        int result = KubeJSNumbers.integer(value, "GUI value", min);
        if (result > max) {
            throw new IllegalArgumentException("GUI value exceeds " + max);
        }
        return result;
    }

    static int color(Number value) {
        long bits = ExactIntegers.longValueExact(value);
        if (bits < Integer.MIN_VALUE || bits > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("Expected a 32-bit ARGB color");
        }
        return (int) bits;
    }

    static String choice(String value, Set<String> choices) {
        if (value == null || value.length() > 32 || !choices.contains(value.toUpperCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Expected one of " + choices);
        }
        return value.toUpperCase(Locale.ROOT);
    }

    static String key(String name) {
        if (name == null || name.length() > 128 || !KEY.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid GUI key");
        }
        return name;
    }

    static String action(String name) {
        return name != null && POSITIVE_STEP.matcher(name).matches() ? name : key(name);
    }

    static String text(Object value) {
        if (!(value instanceof CharSequence string) || string.length() > 512) {
            throw new IllegalArgumentException("Expected GUI text of at most 512 characters");
        }
        return string.toString();
    }

    static ResourceLocation id(String name) {
        if (name == null || name.length() > 256 || name.indexOf(':') <= 0 || name.endsWith(":") || name.contains("..") || name.contains("//")) {
            throw new IllegalArgumentException("Expected a full GUI resource ID");
        }
        var id = ResourceLocation.tryParse(name);
        if (id == null || id.getNamespace().equals(".") || id.getPath().startsWith("/") || id.getPath().endsWith("/") || ("/" + id.getPath() + "/").contains("/./")) {
            throw new IllegalArgumentException("Invalid GUI resource ID");
        }
        return id;
    }

    static Slice slice(String path, Number atlasWidth, Number atlasHeight, Number u, Number v, Number width, Number height, Number border) {
        var texture = id(path);
        if (!texture.getPath().startsWith("textures/") || !texture.getPath().endsWith(".png")) {
            throw new IllegalArgumentException("Expected a textures/...png resource");
        }
        return new Slice(texture, rect(0, 0, atlasWidth, atlasHeight), rect(u, v, width, height), integer(border, 0, MAX_EDGE));
    }
}
