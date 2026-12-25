package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.module.UiBindingSource;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Objects;

public final class ResourceGaugeElement extends UiContainer {

    private final Action activate;

    public ResourceGaugeElement(UiBounds bounds, String instance, BoundProgressBarElement.Direction direction, int color, Action activate) {
        super(UiLayer.FOREGROUND, bounds, false);
        String key = instance + ".";
        this.activate = Objects.requireNonNull(activate);
        var area = new UiBounds(0, 0, bounds.width(), bounds.height());
        add(new GradientRectElement(UiLayer.BEHIND_SLOTS, area, 0xFF373737));
        add(new BoundProgressBarElement(UiLayer.BEHIND_SLOTS, area, key + "ratio", direction, color));
        add(new BoundTooltipElement(UiLayer.OVERLAY, area, source -> List.of(
                Component.literal(source.get(key + "label").text()),
                Component.literal(source.get(key + "amount").text() + " / " + source.get(key + "capacity").text()))));
    }

    @Override
    boolean paintsContainer() {
        return true;
    }

    @Override
    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        return activate.press(event);
    }
}
