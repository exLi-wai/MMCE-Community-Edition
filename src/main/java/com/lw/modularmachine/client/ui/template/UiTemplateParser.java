package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Strict, non-recursive parser for the small resource-pack template language. */
final class UiTemplateParser {

    private static final Set<String> ROOT = Set.of("window", "style", "rules", "elements");
    private static final Set<String> STYLE = Set.of("background", "slot", "text_color", "shadow", "scale", "padding", "gap");
    private static final Set<String> RULE = Set.of("id", "x", "y", "width", "height", "columns", "align", "layer", "order", "visible_when");
    private static final Set<String> ELEMENT = Set.of("id", "kind", "x", "y", "width", "height", "layer", "binding", "direction", "color", "from", "to", "text", "texture", "u", "v", "action", "visible_when");
    private static final int MAX = 4096;

    private UiTemplateParser() {}

    static UiTemplateLoader.Template parse(String source, Predicate<ResourceLocation> textures) {
        var root = JsonParser.parseString(source).getAsJsonObject();
        keys(root, ROOT);
        UiBounds window = root.has("window") ? bounds(root.getAsJsonObject("window"), "window", false) : null;
        UiStyle style = root.has("style") ? style(root.getAsJsonObject("style"), textures) : null;
        var rules = new HashMap<String, UiBlueprint.Rule>();
        if (root.has("rules")) {
            var array = root.getAsJsonArray("rules");
            if (array.size() > UiTemplateLoader.MAX_ELEMENTS) throw new IllegalArgumentException("Too many rules");
            for (var value : array) {
                var object = value.getAsJsonObject();
                keys(object, RULE);
                String id = identifier(string(object, "id"));
                if (rules.put(id, rule(object)) != null) throw new IllegalArgumentException("Duplicate rule " + id);
            }
        }
        var elements = new ArrayList<UiTemplateLoader.Element>();
        var ids = new HashSet<String>();
        if (root.has("elements")) {
            var array = root.getAsJsonArray("elements");
            if (array.size() > UiTemplateLoader.MAX_ELEMENTS) throw new IllegalArgumentException("Too many elements");
            for (var value : array) {
                var object = value.getAsJsonObject();
                keys(object, ELEMENT);
                String id = identifier(string(object, "id"));
                if (!ids.add(id)) throw new IllegalArgumentException("Duplicate element " + id);
                elements.add(element(object, id, textures));
            }
        }
        return new UiTemplateLoader.Template(window, style, Map.copyOf(rules), List.copyOf(elements));
    }

    private static UiTemplateLoader.Element element(JsonObject object, String id, Predicate<ResourceLocation> textures) {
        var rule = rule(object);
        String kind = string(object, "kind");
        String action = object.has("action") ? identifier(string(object, "action")) : null;
        return switch (kind) {
            case "text" -> new UiTemplateLoader.Element(id, rule, action, (layer, area, style, ignored) -> new com.lw.modularmachine.client.ui.BoundLabelElement(layer, area, string(object, "text"), false, style.color(), style.shadow(), style.scale()));
            case "gradient" -> new UiTemplateLoader.Element(id, rule, action, (layer, area, style, ignored) -> UiControls.gradient(layer, area, integer(object, "from"), integer(object, "to"), false));
            case "progress" -> new UiTemplateLoader.Element(id, rule, action, (layer, area, style, ignored) -> new com.lw.modularmachine.client.ui.BoundProgressBarElement(layer, area, identifier(string(object, "binding")), com.lw.modularmachine.client.ui.BoundProgressBarElement.Direction.valueOf(string(object, "direction")), integer(object, "color")));
            case "tooltip" -> new UiTemplateLoader.Element(id, rule, action, (layer, area, style, ignored) -> UiControls.tooltip(layer, area, string(object, "text")));
            case "button" -> new UiTemplateLoader.Element(id, rule, action, (layer, area, style, runnable) -> UiControls.button(layer, area, string(object, "text"), runnable, style));
            case "texture" -> {
                var texture = ResourceLocation.parse(string(object, "texture"));
                if (!textures.test(texture)) throw new IllegalArgumentException("Missing texture " + texture);
                yield new UiTemplateLoader.Element(id, rule, action, (layer, area, style, ignored) -> new com.lw.modularmachine.client.ui.TextureRegionElement(layer, area, new GuiTextures.Atlas(texture, 256, 256), integer(object, "u"), integer(object, "v")));
            }
            default -> throw new IllegalArgumentException("Unknown UI element kind");
        };
    }

    private static UiStyle style(JsonObject object, Predicate<ResourceLocation> textures) {
        keys(object, STYLE);
        var background = object.has("background") ? slice(object.getAsJsonObject("background"), textures) : null;
        var slot = object.has("slot") ? slice(object.getAsJsonObject("slot"), textures) : null;
        float scale = object.has("scale") ? object.get("scale").getAsFloat() : 1;
        return new UiStyle(background, slot, object.has("text_color") ? integer(object, "text_color") : 0xFFFFFFFF,
                !object.has("shadow") || object.get("shadow").getAsBoolean(), scale,
                object.has("padding") ? integer(object, "padding") : 0,
                object.has("gap") ? integer(object, "gap") : 0);
    }

    private static GuiTextures.NineSlice slice(JsonObject object, Predicate<ResourceLocation> textures) {
        var allowed = Set.of("texture", "u", "v", "width", "height", "texture_width", "texture_height", "border");
        keys(object, allowed);
        var texture = ResourceLocation.parse(string(object, "texture"));
        if (!textures.test(texture)) throw new IllegalArgumentException("Missing texture " + texture);
        return new GuiTextures.NineSlice(texture, integer(object, "u"), integer(object, "v"), integer(object, "width"), integer(object, "height"),
                integer(object, "texture_width"), integer(object, "texture_height"), integer(object, "border"));
    }

    private static UiBlueprint.Rule rule(JsonObject object) {
        var bounds = bounds(object, "rule", true);
        int columns = object.has("columns") ? integer(object, "columns") : 0;
        if (columns < 0 || columns > 64) throw new IllegalArgumentException("Invalid column count");
        var align = object.has("align") ? UiBlueprint.Align.valueOf(string(object, "align")) : UiBlueprint.Align.START;
        var layer = object.has("layer") ? UiLayer.valueOf(string(object, "layer")) : null;
        var visible = object.has("visible_when") ? predicate(object.getAsJsonObject("visible_when")) : UiBindingPredicate.ALWAYS;
        return new UiBlueprint.Rule(bounds, object.has("order") ? integer(object, "order") : 0, visible, columns, align, layer);
    }

    private static UiBindingPredicate predicate(JsonObject object) {
        keys(object, Set.of("key", "op", "value"));
        String key = identifier(string(object, "key"));
        String op = object.has("op") ? string(object, "op") : "exists";
        return switch (op) {
            case "exists" -> UiBindingPredicate.exists(key);
            case "flag" -> UiBindingPredicate.flag(key);
            case "eq" -> UiBindingPredicate.equal(key, new com.lw.modularmachine.menu.module.UiBindingValue.TextValue(string(object, "value")));
            case "lt", "le", "gt", "ge" -> UiBindingPredicate.compare(key, UiBindingPredicate.Comparison.valueOf(op.toUpperCase()), new com.lw.modularmachine.menu.module.UiBindingValue.DoubleValue(object.get("value").getAsDouble()));
            default -> throw new IllegalArgumentException("Unknown visible_when operator");
        };
    }

    private static UiBounds bounds(JsonObject object, String label, boolean optional) {
        if (optional && !(object.has("x") || object.has("y") || object.has("width") || object.has("height"))) return null;
        int x = integer(object, "x"), y = integer(object, "y"), width = integer(object, "width"), height = integer(object, "height");
        if (x < -MAX || y < -MAX || width < 1 || height < 1 || width > MAX || height > MAX || x > MAX - width || y > MAX - height) throw new IllegalArgumentException("Invalid " + label + " bounds");
        return new UiBounds(x, y, width, height);
    }

    private static void keys(JsonObject object, Set<String> allowed) {
        for (var entry : object.entrySet()) if (!allowed.contains(entry.getKey())) throw new IllegalArgumentException("Unknown UI field " + entry.getKey());
    }

    private static int integer(JsonObject object, String key) {
        return object.get(key).getAsInt();
    }

    private static String string(JsonObject object, String key) {
        return object.get(key).getAsString();
    }

    private static String identifier(String value) {
        return com.lw.modularmachine.api.client.controller.ControllerUi.checkedKey(value);
    }
}
