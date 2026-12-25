package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;

import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class TabPaneElement extends UiContainer {

    private final List<String> labels = new ArrayList<>();
    private final int bar;
    private int active;

    public TabPaneElement(UiBounds bounds, int bar) {
        super(UiLayer.FOREGROUND, bounds, false);
        if (bar <= 0 || bar >= bounds.height() || bounds.width() <= 0) {
            throw new IllegalArgumentException("Invalid tab header");
        }
        this.bar = bar;
    }

    public AbsoluteLayer page(String label) {
        labels.add(label);
        return add(new AbsoluteLayer(new UiBounds(0, bar, bounds().width(), bounds().height() - bar), false));
    }

    public int active() {
        return active;
    }

    public void select(int index) {
        Objects.checkIndex(index, labels.size());
        if (index != active) {
            invalidateInput();
            active = index;
        }
    }

    @Override
    boolean paintsContainer() {
        return true;
    }

    @Override
    List<UiElement> layoutChildren(UiBindingSource bindings) {
        return labels.isEmpty() ? List.of() : List.of(children().get(active));
    }

    @Override
    public void draw(UiRenderContext context) {
        for (int i = 0; i < labels.size(); i++) {
            int x = i * bounds().width() / labels.size();
            int right = (i + 1) * bounds().width() / labels.size();
            context.graphics().fill(x, 0, right - 1, bar - 1, i == active ? 0xFFE8E8E8 : 0xFF909090);
            var text = context.font().plainSubstrByWidth(labels.get(i), Math.max(0, right - x - 3));
            context.graphics().drawCenteredString(context.font(), text, (x + right) / 2, (bar - 8) / 2, 0xFF404040);
            if (context.hovered() && context.mouseX() >= x && context.mouseX() < right && context.mouseY() < bar) {
                context.tooltip(List.of(Component.literal(labels.get(i))));
            }
        }
    }

    @Override
    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        if (!labels.isEmpty() && event.kind() == UiEvent.Kind.PRESS && event.code() == 0 && event.y() < bar) {
            int index = 0;
            while (index + 1 < labels.size() && event.x() >= (index + 1) * bounds().width() / labels.size()) {
                index++;
            }
            select(index);
            return true;
        }
        return false;
    }
}
