package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.api.client.controller.ControllerUi;
import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.BoundLabelElement;
import com.lw.modularmachine.client.ui.BoundProgressBarElement;
import com.lw.modularmachine.client.ui.BoundTooltipElement;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.GradientRectElement;
import com.lw.modularmachine.client.ui.TextureRegionElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiElement;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;

/** This is the only translation from script values into executable controls. Actions are supplied by the host. */
public final class UiControls {

    private final AbsoluteLayer layer;
    private final UiStyle style;
    private final Map<String, Runnable> actions;
    private List<ControllerUi.Command> previous = List.of();

    public UiControls(AbsoluteLayer panel, UiStyle style, Map<String, Runnable> actions) {
        layer = panel.add(new AbsoluteLayer(new UiBounds(0, 0, panel.bounds().width(), panel.bounds().height()), false));
        this.style = style;
        this.actions = Map.copyOf(actions);
    }

    public void update(ControllerUi ui) {
        var commands = ui == null ? List.<ControllerUi.Command>of() : ui.commands();
        if (previous.equals(commands)) {
            return;
        }
        layer.clear();
        for (var command : commands) {
            var box = command.area();
            var paint = UiLayer.valueOf(box.layer());
            var area = new UiBounds(box.x(), box.y(), box.width(), box.height());
            UiElement element = switch (command) {
                case ControllerUi.Text t -> new BoundLabelElement(paint, area, t.text(), false, style.color(), style.shadow(), style.scale());
                case ControllerUi.Gradient g -> gradient(paint, area, g.from(), g.to(), false);
                case ControllerUi.Texture t -> new TextureRegionElement(paint, area, new GuiTextures.Atlas(t.texture(), 256, 256), t.u(), t.v());
                case ControllerUi.Progress p -> new BoundProgressBarElement(paint, area, p.binding(), BoundProgressBarElement.Direction.valueOf(p.direction()), p.color());
                case ControllerUi.Tooltip t -> tooltip(paint, area, t.text());
                case ControllerUi.Button b -> button(paint, area, b.label(), actions.get(b.action()), style);
            };
            layer.add(element);
        }
        previous = commands;
    }

    static UiElement gradient(UiLayer layer, UiBounds area, int from, int to, boolean horizontal) {
        var colors = new GradientRectElement.Colors(from, to);
        return new GradientRectElement(layer, area, horizontal, colors, colors, UiBindingPredicate.ALWAYS);
    }

    static UiElement tooltip(UiLayer layer, UiBounds area, String text) {
        return new BoundTooltipElement(layer, area, source -> List.of(Component.literal(BoundLabelElement.interpolate(text, source))));
    }

    static UiElement button(UiLayer layer, UiBounds area, String label, Runnable action, UiStyle style) {
        return new CustomDrawElement(layer, area, c -> {
            var text = BoundLabelElement.interpolate(label, c.bindings());
            int color = action == null ? 0xFF505050 : c.hovered() ? 0xFF577682 : 0xFF455560;
            c.graphics().fill(0, 0, area.width(), area.height(), color);
            c.clipped(new UiBounds(0, 0, area.width(), area.height()), () -> c.panel().scaled(style.scale(), () -> {
                int x = ((int) (area.width() / style.scale()) - c.font().width(text)) / 2;
                int y = ((int) (area.height() / style.scale()) - c.font().lineHeight) / 2;
                c.graphics().drawString(c.font(), text, x, y, style.color(), style.shadow());
            }));
        }, (event, source, ignored) -> {
            if (event.kind() != UiEvent.Kind.PRESS || event.code() != 0) {
                return false;
            }
            if (action != null) {
                action.run();
            }
            return true;
        });
    }
}
