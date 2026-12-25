package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.util.client.gui.GuiTextures;

public final class NineSliceElement extends UiElement {

    private final GuiTextures.NineSlice source;

    public NineSliceElement(UiLayer layer, UiBounds bounds, GuiTextures.NineSlice source) {
        super(layer, bounds);
        this.source = source;
    }

    public void slices(GuiTextures.SliceConsumer draw) {
        GuiTextures.slices(source, 0, 0, bounds().width(), bounds().height(), draw);
    }

    @Override
    public void draw(UiRenderContext context) {
        GuiTextures.blitNineSlice(context.graphics(), source, 0, 0, bounds().width(), bounds().height());
    }
}
