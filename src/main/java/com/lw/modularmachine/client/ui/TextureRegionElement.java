package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiTextures;

public final class TextureRegionElement extends UiElement {

    /** A non-null binding selects the frame by ratio, otherwise ticks advance it. */
    public record Frames(int count, int stepU, int stepV, int ticks, String binding) {

        public Frames {
            if (count < 1 || ticks < 1) {
                throw new IllegalArgumentException("Invalid animation parameters");
            }
        }

        public int index(long tick, UiBindingSource source) {
            return binding == null ? Math.floorMod(tick / ticks, count) : Math.min(count - 1, (int) (source.ratio(binding) * count));
        }
    }

    private final GuiTextures.Atlas atlas;
    private final int u, v;
    private final Frames frames;

    public TextureRegionElement(UiLayer layer, UiBounds bounds, GuiTextures.Atlas atlas, int u, int v) {
        this(layer, bounds, atlas, u, v, new Frames(1, 0, 0, 1, null));
    }

    public TextureRegionElement(UiLayer layer, UiBounds bounds, GuiTextures.Atlas atlas, int u, int v, Frames frames) {
        super(layer, bounds);
        this.atlas = atlas;
        this.u = u;
        this.v = v;
        this.frames = frames;
    }

    @Override
    public void draw(UiRenderContext context) {
        int frame = frames.index(context.tick(), context.bindings());
        atlas.draw(context.graphics(), 0, 0, u + frame * frames.stepU(), v + frame * frames.stepV(), bounds().width(), bounds().height());
    }
}
