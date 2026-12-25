package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Function;

public final class BoundTooltipElement extends UiElement {

    private final Function<UiBindingSource, List<Component>> lines;

    public BoundTooltipElement(UiLayer layer, UiBounds bounds, Function<UiBindingSource, List<Component>> lines) {
        super(layer, bounds);
        this.lines = lines;
    }

    @Override
    public void draw(UiRenderContext context) {
        if (context.hovered()) {
            context.tooltip(lines.apply(context.bindings()));
        }
    }
}
