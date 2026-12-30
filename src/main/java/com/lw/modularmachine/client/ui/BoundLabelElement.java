package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;

import net.minecraft.network.chat.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BoundLabelElement extends UiElement {

    private static final Pattern KEY = Pattern.compile("[{]([a-zA-Z0-9_.-]+)[}]");
    private final String text;
    private final boolean translation;
    private final int color;
    private final boolean shadow;
    private final float scale;

    public BoundLabelElement(UiLayer layer, UiBounds bounds, String text, boolean translation, int color, boolean shadow, float scale) {
        super(layer, bounds);
        if (!Float.isFinite(scale) || scale <= 0) {
            throw new IllegalArgumentException("Invalid label scale");
        }
        this.text = text;
        this.translation = translation;
        this.color = color;
        this.shadow = shadow;
        this.scale = scale;
    }

    public static String interpolate(String template, UiBindingSource source) {
        return KEY.matcher(template).replaceAll(m -> Matcher.quoteReplacement(source.get(m.group(1)).text()));
    }

    @Override
    public void draw(UiRenderContext context) {
        Component label;
        if (translation) {
            label = Component.translatable(text);
        } else {
            label = Component.literal(interpolate(text, context.bindings()));
        }
        context.panel().scaled(scale, () -> context.graphics().drawString(context.font(), label, 0, 0, color, shadow));
    }
}
