package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.api.client.controller.ControllerUi;
import com.lw.modularmachine.client.ui.BoundLabelElement;
import com.lw.modularmachine.client.ui.BoundProgressBarElement;
import com.lw.modularmachine.client.ui.NineSliceElement;
import com.lw.modularmachine.client.ui.TextureRegionElement;
import com.lw.modularmachine.client.ui.TextureRegionElement.Frames;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingPredicate.Condition;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Parse all required fields once. Mounted factories capture validated values, never the JSON tree. */
final class UiTemplateParser {

    private static final Set<String> ROOT = Set.of("window", "layout", "style", "rules", "elements");
    private static final Set<String> STYLE = Set.of("background", "slot", "scroll_background", "button", "text_color", "shadow", "scale", "padding", "gap");
    private static final Set<String> RULE = Set.of("id", "x", "y", "width", "height", "columns", "align", "layer", "order", "visible_when");
    private static final Set<String> POSITIVE_STEPS = Set.of(
            "parallel.delta_+1", "parallel.delta_+10", "parallel.delta_+100",
            "group.delta_+1", "group.delta_+10", "group.delta_+100");
    private static final Set<String> ELEMENT = Set.of("id", "kind", "x", "y", "width", "height", "layer", "visible_when", "floating");
    private static final Map<String, Set<String>> FIELDS = Map.of(
            "text", Set.of("text"), "tooltip", Set.of("text"), "button", Set.of("text", "action"),
            "gradient", Set.of("from", "to"), "progress", Set.of("binding", "direction", "color", "empty", "fill"),
            "texture", Set.of("texture", "u", "v", "texture_width", "texture_height", "frames"),
            "nine_slice", Set.of("source"));
    private static final Set<String> SOURCE = Set.of("texture", "u", "v", "width", "height", "texture_width", "texture_height", "border");
    private static final int MAX = 4096;
    private static final int MAX_CONDITION_DEPTH = 8;
    private static final int MAX_CHILDREN = 16;
    private static final int MAX_CONDITIONS = 256;
    private final Consumer<GuiTextures.Atlas> textures;
    private int conditions;

    private UiTemplateParser(Consumer<GuiTextures.Atlas> textures) {
        this.textures = textures;
    }

    static UiTemplateLoader.Template parse(String source, Consumer<GuiTextures.Atlas> textures) {
        return new UiTemplateParser(textures).parse(UiTemplateJson.read(source));
    }

    private UiTemplateLoader.Template parse(JsonObject root) {
        keys(root, ROOT);
        UiBounds window = null;
        if (root.has("window")) {
            var box = root.getAsJsonObject("window");
            keys(box, Set.of("x", "y", "width", "height"));
            window = bounds(box, true);
            if (window.x() != 0 || window.y() != 0) {
                throw new IllegalArgumentException("Windows must be centered");
            }
        }
        UiBlueprint.Layout layout = null;
        if (root.has("layout")) {
            layout = switch (string(root, "layout")) {
                case "auto" -> UiBlueprint.Layout.AUTO;
                case "tabs" -> UiBlueprint.Layout.TABS;
                case "absolute" -> UiBlueprint.Layout.ABSOLUTE;
                default -> throw new IllegalArgumentException("Unknown layout");
            };
        }
        UiStyle style = null;
        if (root.has("style")) {
            style = style(root.getAsJsonObject("style"));
        }
        var rules = new HashMap<String, UiBlueprint.Rule>();
        if (root.has("rules")) {
            var array = root.getAsJsonArray("rules");
            for (var value : array) {
                var object = value.getAsJsonObject();
                keys(object, RULE);
                String id = identifier(object, "id");
                if (rules.put(id, rule(object, false)) != null) {
                    throw new IllegalArgumentException("Duplicate rule " + id);
                }
            }
        }
        var elements = new ArrayList<UiTemplateLoader.Element>();
        var ids = new HashSet<String>();
        if (root.has("elements")) {
            var array = root.getAsJsonArray("elements");
            for (var value : array) {
                var object = value.getAsJsonObject();
                String id = identifier(object, "id");
                if (!ids.add(id) || rules.containsKey(id)) {
                    throw new IllegalArgumentException("Duplicate element " + id);
                }
                elements.add(element(object, id));
            }
        }
        return new UiTemplateLoader.Template(window, layout, style, Map.copyOf(rules), List.copyOf(elements));
    }

    private UiTemplateLoader.Element element(JsonObject object, String id) {
        String kind = string(object, "kind");
        var fields = FIELDS.get(kind);
        if (fields == null) {
            throw new IllegalArgumentException("Unknown element " + id);
        }
        for (var key : object.keySet()) {
            if (!ELEMENT.contains(key) && !fields.contains(key)) {
                throw new IllegalArgumentException("Unexpected " + kind + " field " + key);
            }
        }
        var rule = rule(object, true);
        String action = kind.equals("button") ? identifier(object, "action") : null;
        String text;
        if (fields.contains("text")) {
            text = ControllerUi.checkedText(string(object, "text"));
        } else {
            text = null;
        }
        UiTemplateLoader.Paint paint = switch (kind) {
            case "text" -> (layer, area, style, ignored) -> new BoundLabelElement(layer, area, text, false, style.color(), style.shadow(), style.scale());
            case "tooltip" -> (layer, area, style, ignored) -> UiControls.tooltip(layer, area, text);
            case "button" -> (layer, area, style, button) -> UiControls.button(layer, area, text, button, style);
            case "gradient" -> {
                int from = color(object, "from"), to = color(object, "to");
                yield (layer, area, style, ignored) -> UiControls.gradient(layer, area, from, to, false);
            }
            case "progress" -> {
                var key = identifier(object, "binding");
                var direction = BoundProgressBarElement.Direction.valueOf(string(object, "direction"));
                if (object.has("color") == object.has("fill")) {
                    throw new IllegalArgumentException("Progress requires exactly one of color and fill");
                }
                int color = object.has("color") ? color(object, "color") : 0;
                var empty = surface(object, "empty");
                var fill = surface(object, "fill");
                yield (layer, area, style, ignored) -> new BoundProgressBarElement(layer, area, key, direction, color, empty, fill);
            }
            case "texture" -> {
                var atlas = atlas(object);
                int u = integer(object, "u"), v = integer(object, "v");
                Frames frames;
                if (object.has("frames")) {
                    frames = frames(object.getAsJsonObject("frames"));
                } else {
                    frames = Frames.STILL;
                }
                frames.validate(atlas, u, v, rule.bounds());
                yield (layer, area, style, ignored) -> new TextureRegionElement(layer, area, atlas, u, v, frames);
            }
            case "nine_slice" -> {
                var source = slice(object.getAsJsonObject("source"));
                yield (layer, area, style, ignored) -> new NineSliceElement(layer, area, source);
            }
            default -> throw new IllegalArgumentException("Unknown element");
        };
        return new UiTemplateLoader.Element(id, rule, action, object.has("floating") && bool(object, "floating"), paint);
    }

    private UiStyle style(JsonObject object) {
        keys(object, STYLE);
        float scale = object.has("scale") ? number(object, "scale").getAsFloat() : 1;
        return new UiStyle(surface(object, "background"), surface(object, "slot"), surface(object, "scroll_background"), surface(object, "button"),
                object.has("text_color") ? color(object, "text_color") : 0xFFFFFFFF,
                !object.has("shadow") || bool(object, "shadow"), scale, integer(object, "padding", 0), integer(object, "gap", 0));
    }

    private GuiTextures.Atlas atlas(JsonObject object) {
        var atlas = new GuiTextures.Atlas(ControllerUi.checkedTexture(string(object, "texture")),
                integer(object, "texture_width", 256), integer(object, "texture_height", 256));
        textures.accept(atlas);
        return atlas;
    }

    private GuiTextures.NineSlice surface(JsonObject object, String key) {
        if (!object.has(key)) {
            return null;
        }

        return slice(object.getAsJsonObject(key));
    }

    private GuiTextures.NineSlice slice(JsonObject object) {
        keys(object, SOURCE);
        var atlas = atlas(object);
        GuiTextures.Borders border;
        if (object.has("border") && object.get("border").isJsonObject()) {
            var edges = object.getAsJsonObject("border");
            keys(edges, Set.of("left", "top", "right", "bottom"));
            border = new GuiTextures.Borders(integer(edges, "left"), integer(edges, "top"), integer(edges, "right"), integer(edges, "bottom"));
        } else {
            border = new GuiTextures.Borders(integer(object, "border", 0));
        }
        return new GuiTextures.NineSlice(atlas.texture(), integer(object, "u"), integer(object, "v"), integer(object, "width"), integer(object, "height"),
                atlas.width(), atlas.height(), border);
    }

    private static Frames frames(JsonObject object) {
        keys(object, Set.of("count", "step_u", "step_v", "ticks", "binding"));
        if (object.has("binding") == object.has("ticks")) {
            throw new IllegalArgumentException("Frames require exactly one of ticks and binding");
        }
        return new Frames(integer(object, "count"), integer(object, "step_u", 0), integer(object, "step_v", 0),
                integer(object, "ticks", 1), object.has("binding") ? identifier(object, "binding") : null);
    }

    private UiBlueprint.Rule rule(JsonObject object, boolean element) {
        boolean placed = element || object.has("x") || object.has("y") || object.has("width") || object.has("height");
        var bounds = placed ? bounds(object, false) : null;
        int columns = integer(object, "columns", 0);
        if (object.has("columns") && (columns < 1 || columns > 64)) {
            throw new IllegalArgumentException("Invalid column count");
        }
        var align = UiBlueprint.Align.START;
        if (object.has("align")) {
            align = UiBlueprint.Align.valueOf(string(object, "align"));
        }
        UiLayer layer = null;
        if (element || object.has("layer")) {
            layer = UiLayer.valueOf(string(object, "layer"));
        }
        UiBindingPredicate visible = UiBindingPredicate.ALWAYS;
        if (object.has("visible_when")) {
            visible = predicate(object.getAsJsonObject("visible_when"), 1);
        }

        return new UiBlueprint.Rule(bounds, integer(object, "order", 0), visible, columns, align, layer);
    }

    private Condition predicate(JsonObject object, int depth) {
        if (depth > MAX_CONDITION_DEPTH || ++conditions > MAX_CONDITIONS) {
            throw new IllegalArgumentException("UI condition budget exceeded");
        }
        String op = object.has("op") ? string(object, "op") : "exists";
        if (op.equals("not")) {
            keys(object, Set.of("op", "condition"));
            return UiBindingPredicate.not(predicate(object.getAsJsonObject("condition"), depth + 1));
        }
        if (op.equals("all") || op.equals("any")) {
            keys(object, Set.of("op", "conditions"));
            var items = object.getAsJsonArray("conditions");
            if (items.size() > MAX_CHILDREN) {
                throw new IllegalArgumentException("Too many subconditions");
            }
            var children = new ArrayList<Condition>();
            for (var item : items) {
                children.add(predicate(item.getAsJsonObject(), depth + 1));
            }
            return op.equals("all") ? UiBindingPredicate.all(children) : UiBindingPredicate.any(children);
        }
        String key = identifier(object, "key");
        if (op.equals("exists") || op.equals("flag")) {
            keys(object, Set.of("op", "key"));
            return op.equals("flag") ? UiBindingPredicate.flag(key) : UiBindingPredicate.exists(key);
        }
        keys(object, Set.of("op", "key", "value"));
        var value = literal(object.getAsJsonPrimitive("value"));
        return switch (op) {
            case "eq" -> UiBindingPredicate.equal(key, value);
            case "ne" -> UiBindingPredicate.not(UiBindingPredicate.equal(key, value));
            case "lt", "le", "gt", "ge" -> UiBindingPredicate.compare(key, UiBindingPredicate.Comparison.valueOf(op.toUpperCase(Locale.ROOT)), value);
            default -> throw new IllegalArgumentException("Unknown visible_when operator");
        };
    }

    private static UiBindingValue literal(JsonPrimitive value) {
        if (value.isBoolean()) {
            return new UiBindingValue.BooleanValue(value.getAsBoolean());
        }
        if (value.isString()) {
            String text = value.getAsString();
            if (text.length() > 512) {
                throw new IllegalArgumentException("UI comparison text too long");
            }
            return new UiBindingValue.TextValue(text);
        }
        if (value.getAsNumber() instanceof Long n) {
            return new UiBindingValue.LongValue(n);
        }

        return new UiBindingValue.DoubleValue(value.getAsDouble());
    }

    private static UiBounds bounds(JsonObject object, boolean window) {
        int x, y;
        if (window) {
            x = integer(object, "x", 0);
            y = integer(object, "y", 0);
        } else {
            x = integer(object, "x");
            y = integer(object, "y");
        }
        int width = integer(object, "width"), height = integer(object, "height");
        if (x < -MAX || y < -MAX || width < 1 || height < 1 || width > MAX || height > MAX || x > MAX - width || y > MAX - height) {
            throw new IllegalArgumentException("Invalid UI bounds");
        }
        return new UiBounds(x, y, width, height);
    }

    private static void keys(JsonObject object, Set<String> allowed) {
        for (var key : object.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unknown UI field " + key);
            }
        }
    }

    private static JsonPrimitive number(JsonObject object, String key) {
        if (!object.has(key) || !object.getAsJsonPrimitive(key).isNumber()) {
            throw new IllegalArgumentException("Expected number for " + key);
        }
        return object.getAsJsonPrimitive(key);
    }

    private static int integer(JsonObject object, String key) {
        return Math.toIntExact(whole(object, key));
    }

    private static int integer(JsonObject object, String key, int fallback) {
        return object.has(key) ? integer(object, key) : fallback;
    }

    private static long whole(JsonObject object, String key) {
        if (number(object, key).getAsNumber() instanceof Long n) {
            return n;
        }
        throw new IllegalArgumentException("Expected integer for " + key);
    }

    private static int color(JsonObject object, String key) {
        long color = whole(object, key);
        if (color < Integer.MIN_VALUE || color > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("Invalid color");
        }
        return (int) color;
    }

    private static boolean bool(JsonObject object, String key) {
        if (!object.getAsJsonPrimitive(key).isBoolean()) {
            throw new IllegalArgumentException("Expected boolean for " + key);
        }
        return object.get(key).getAsBoolean();
    }

    private static String string(JsonObject object, String key) {
        if (!object.has(key) || !object.getAsJsonPrimitive(key).isString()) {
            throw new IllegalArgumentException("Expected string for " + key);
        }
        return object.get(key).getAsString();
    }

    private static String identifier(JsonObject object, String key) {
        String value = string(object, key);
        if (key.equals("action") && POSITIVE_STEPS.contains(value)) {
            return value;
        }
        return ControllerUi.checkedKey(value);
    }
}
