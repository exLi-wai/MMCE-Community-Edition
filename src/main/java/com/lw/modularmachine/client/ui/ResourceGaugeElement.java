package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.port.PortMenuModules;

import net.minecraft.network.chat.Component;

import java.util.List;

public final class ResourceGaugeElement extends UiContainer {

    private final int module;

    public ResourceGaugeElement(UiBounds bounds, ModuleDescriptor descriptor, BoundProgressBarElement.Direction direction, int color, boolean interactive) {
        super(UiLayer.FOREGROUND, bounds, false);
        String key = descriptor.instanceId() + ".";
        module = interactive ? descriptor.moduleIndex() : -1;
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
        if (event.kind() != UiEvent.Kind.PRESS || event.code() != 0 || module < 0) {
            return false;
        }
        actions.send(module, PortMenuModules.ACTIVATE, new byte[0]);
        return true;
    }
}
