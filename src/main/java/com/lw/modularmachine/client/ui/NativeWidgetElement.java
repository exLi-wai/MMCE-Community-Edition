package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;

import net.minecraft.client.gui.components.AbstractWidget;

import java.util.function.BooleanSupplier;

/** Native focus, narration and editing stay with Screen.addWidget. Only the tree paints this child. */
public final class NativeWidgetElement extends UiElement {

    private final AbstractWidget widget;
    private final BooleanSupplier enabled;

    public NativeWidgetElement(UiLayer layer, UiBounds area, AbstractWidget widget, BooleanSupplier enabled) {
        super(layer, area);
        this.widget = widget;
        this.enabled = enabled;
    }

    public AbstractWidget widget() {
        return widget;
    }

    public void sync(UiBounds parent, UiBindingSource bindings) {
        widget.setPosition(parent.x() + bounds().x(), parent.y() + bounds().y());
        widget.visible = visible(bindings);
        widget.active = enabled.getAsBoolean();
        if (!widget.visible || !widget.active) {
            widget.setFocused(false);
        }
    }

    @Override
    public void draw(UiRenderContext context) {
        var area = context.bounds();
        GuiPanelDraw.at(context.graphics(), -area.x(), -area.y(), 0, area.width(), area.height(), ignored -> widget.render(context.graphics(), context.mouseX() + area.x(), context.mouseY() + area.y(), context.partialTick()));
    }
}
