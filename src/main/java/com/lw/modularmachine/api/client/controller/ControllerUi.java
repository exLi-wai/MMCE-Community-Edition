package com.lw.modularmachine.api.client.controller;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** One frame of client proposals. Only value objects cross the callback boundary. */
public final class ControllerUi {

    public static final int MAX_COMMANDS = 64;
    public static final int MAX_PIXELS = 2048;
    private static final Pattern KEY = Pattern.compile("[a-zA-Z0-9_-]+(?:\\.[a-zA-Z0-9_-]+)*");
    private final List<Command> commands = new ArrayList<>();

    public record Area(String layer, int x, int y, int width, int height) {

        public Area {
            if (!List.of("BACKGROUND", "BEHIND_SLOTS", "FOREGROUND", "OVERLAY").contains(layer) || width < 1 || height < 1 || width > MAX_PIXELS || height > MAX_PIXELS || x < -MAX_PIXELS || y < -MAX_PIXELS || x > MAX_PIXELS - width || y > MAX_PIXELS - height) {
                throw new IllegalArgumentException("Invalid UI layer or bounds");
            }
        }
    }

    public sealed interface Command {

        Area area();
    }

    public record Text(Area area, String text) implements Command {}

    public record Gradient(Area area, int from, int to) implements Command {}

    public record Texture(Area area, ResourceLocation texture, int u, int v) implements Command {}

    public record Progress(Area area, String binding, String direction, int color) implements Command {}

    public record Tooltip(Area area, String text) implements Command {}

    public record Button(Area area, String label, String action) implements Command {}

    public List<Command> commands() {
        return List.copyOf(commands);
    }

    public void text(String layer, int x, int y, int w, int h, String text) {
        add(new Text(new Area(layer, x, y, w, h), checkedText(text)));
    }

    public void gradient(String layer, int x, int y, int w, int h, int from, int to) {
        add(new Gradient(new Area(layer, x, y, w, h), from, to));
    }

    public void texture(String layer, int x, int y, int w, int h, String texture, int u, int v) {
        var area = new Area(layer, x, y, w, h);
        if (u < 0 || v < 0 || u > 256 - w || v > 256 - h) {
            throw new IllegalArgumentException("Invalid 256px atlas region");
        }
        add(new Texture(area, checkedTexture(texture), u, v));
    }

    public void progress(String layer, int x, int y, int w, int h, String binding, String direction, int color) {
        if (!List.of("LEFT_TO_RIGHT", "RIGHT_TO_LEFT", "TOP_TO_BOTTOM", "BOTTOM_TO_TOP").contains(direction)) {
            throw new IllegalArgumentException("Unknown progress direction");
        }
        add(new Progress(new Area(layer, x, y, w, h), checkedKey(binding), direction, color));
    }

    public void tooltip(String layer, int x, int y, int w, int h, String text) {
        add(new Tooltip(new Area(layer, x, y, w, h), checkedText(text)));
    }

    public void button(String layer, int x, int y, int w, int h, String label, String action) {
        add(new Button(new Area(layer, x, y, w, h), checkedText(label), checkedKey(action)));
    }

    private void add(Command command) {
        if (commands.size() >= MAX_COMMANDS) {
            throw new IllegalArgumentException("Controller UI command budget exceeded");
        }
        commands.add(command);
    }

    public static ResourceLocation checkedTexture(String value) {
        if (value == null || value.length() > 256 || value.contains("..") || value.contains("//")) {
            throw new IllegalArgumentException("Invalid UI texture");
        }
        var id = ResourceLocation.parse(value);
        if (!id.getPath().startsWith("textures/") || !id.getPath().endsWith(".png")) {
            throw new IllegalArgumentException("Expected a PNG texture path");
        }
        return id;
    }

    public static String checkedKey(String key) {
        if (key == null || key.length() > 128 || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid UI binding or action name");
        }
        return key;
    }

    public static String checkedText(String value) {
        if (value == null || value.length() > 512) {
            throw new IllegalArgumentException("UI text exceeds 512 characters");
        }
        int count = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == '{') {
                int end = value.indexOf('}', i + 1);
                if (end < 0 || ++count > 32) {
                    throw new IllegalArgumentException("Invalid UI text binding");
                }
                checkedKey(value.substring(i + 1, end));
                i = end;
            } else if (value.charAt(i) == '}') {
                throw new IllegalArgumentException("Unexpected closing brace");
            }
        }
        return value;
    }
}
