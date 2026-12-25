package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;

import java.util.function.Consumer;

public class CustomDrawElement extends UiElement {

    @FunctionalInterface
    public interface Input {

        boolean handle(UiEvent event, UiBindingSource source, UiRoot.Actions actions);
    }

    private final Consumer<UiRenderContext> paint;
    private final Input handler;

    public CustomDrawElement(UiLayer layer, UiBounds bounds, Consumer<UiRenderContext> paint) {
        this(layer, bounds, paint, (event, source, actions) -> false);
    }

    public CustomDrawElement(UiLayer layer, UiBounds bounds, Consumer<UiRenderContext> paint, Input handler) {
        super(layer, bounds);
        this.paint = paint;
        this.handler = handler;
    }

    @Override
    public void draw(UiRenderContext context) {
        paint.accept(context);
    }

    @Override
    public boolean input(UiEvent event, UiBindingSource bindings, UiRoot.Actions actions) {
        return handler.handle(event, bindings, actions);
    }
}
