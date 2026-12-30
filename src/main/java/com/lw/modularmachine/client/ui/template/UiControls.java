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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** This is the only translation from script values into executable controls. Actions are supplied by the host. */
public final class UiControls {

    private final AbsoluteLayer layer;
    private final UiStyle style;
    private final Map<String, Action> actions;
    private List<ControllerUi.Command> previous = List.of();

    /** Only the host can grant an action. Availability may change between paint and click. */
    public record Action(BooleanSupplier enabled, Runnable execute) {

        public static final Action DISABLED = new Action(() -> false, () -> {});

        public Action {
            Objects.requireNonNull(enabled);
            Objects.requireNonNull(execute);
        }

        public void invoke() {
            if (enabled.getAsBoolean()) {
                execute.run();
            }
        }

        public boolean press(UiEvent event) {
            if (event.kind() != UiEvent.Kind.PRESS) {
                return false;
            }
            if (event.code() == 0) {
                invoke();
            }
            return true;
        }
    }

    public UiControls(AbsoluteLayer panel, UiStyle style, Map<String, Action> actions) {
        layer = panel.add(new AbsoluteLayer(new UiBounds(0, 0, panel.bounds().width(), panel.bounds().height()), false));
        this.style = style;
        this.actions = Map.copyOf(actions);
    }

    public void update(ControllerUi ui) {
        var commands = ui == null ? List.<ControllerUi.Command>of() : ui.commands();
        if (previous.equals(commands)) {
            return;
        }
        var next = new ArrayList<UiElement>();
        for (var command : commands) {
            var box = command.area();
            var paint = UiLayer.valueOf(box.layer());
            var area = new UiBounds(box.x(), box.y(), box.width(), box.height()).requireInside(layer.bounds().width(), layer.bounds().height());
            UiElement element = switch (command) {
                case ControllerUi.Text t -> {
                    var label = new BoundLabelElement(paint, new UiBounds(0, 0, area.width(), area.height()), t.text(), false, style.color(), style.shadow(), style.scale());
                    var clip = new AbsoluteLayer(area, true);
                    clip.add(label);
                    yield clip;
                }
                case ControllerUi.Gradient g -> gradient(paint, area, g.from(), g.to(), false);
                case ControllerUi.Texture t -> new TextureRegionElement(paint, area, new GuiTextures.Atlas(t.texture(), 256, 256), t.u(), t.v());
                case ControllerUi.Progress p -> new BoundProgressBarElement(paint, area, p.binding(), BoundProgressBarElement.Direction.valueOf(p.direction()), p.color());
                case ControllerUi.Tooltip t -> tooltip(paint, area, t.text());
                case ControllerUi.Button b -> button(paint, area, b.label(), actions.get(b.action()), style);
            };
            next.add(element);
        }
        layer.clear();
        next.forEach(layer::add);
        previous = commands;
    }

    /** Drop the previous frame after a malformed or unauthorized proposal. */
    public void clear() {
        if (!previous.isEmpty()) {
            layer.clear();
            previous = List.of();
        }
    }

    static UiElement gradient(UiLayer layer, UiBounds area, int from, int to, boolean horizontal) {
        var colors = new GradientRectElement.Colors(from, to);
        return new GradientRectElement(layer, area, horizontal, colors, colors, UiBindingPredicate.ALWAYS);
    }

    static UiElement tooltip(UiLayer layer, UiBounds area, String text) {
        return new BoundTooltipElement(layer, area, source -> List.of(Component.literal(BoundLabelElement.interpolate(text, source))));
    }

    static UiElement button(UiLayer layer, UiBounds area, String label, Action action, UiStyle style) {
        if (action == null) {
            throw new IllegalArgumentException("Unauthorized UI action");
        }
        return new CustomDrawElement(layer, area, c -> {
            var text = BoundLabelElement.interpolate(label, c.bindings());
            boolean enabled = action.enabled().getAsBoolean();
            if (style.button() == null) {
                int color;
                if (!enabled) {
                    color = 0xFF505050;
                } else if (c.hovered()) {
                    color = 0xFF577682;
                } else {
                    color = 0xFF455560;
                }
                c.graphics().fill(0, 0, area.width(), area.height(), color);
            } else {
                GuiTextures.blitNineSlice(c.graphics(), style.button(), 0, 0, area.width(), area.height());
                if (!enabled || c.hovered()) {
                    c.graphics().fill(0, 0, area.width(), area.height(), enabled ? 0x30FFFFFF : 0x70000000);
                }
            }
            c.clipped(new UiBounds(0, 0, area.width(), area.height()), () -> c.panel().scaled(style.scale(), () -> {
                int x = ((int) (area.width() / style.scale()) - c.font().width(text)) / 2;
                int y = ((int) (area.height() / style.scale()) - c.font().lineHeight) / 2;
                c.graphics().drawString(c.font(), text, x, y, enabled ? style.color() : 0xFF999999, style.shadow());
            }));
        }, (event, source, ignored) -> action.press(event));
    }
}
