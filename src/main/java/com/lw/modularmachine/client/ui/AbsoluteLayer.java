package com.lw.modularmachine.client.ui;

/** Fixed pixel offsets, independent of the atlas size or GUI scale. */
public final class AbsoluteLayer extends UiContainer {

    public AbsoluteLayer(UiBounds bounds, boolean clip) {
        super(UiLayer.BACKGROUND, bounds, clip);
    }
}
