package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiTextures;

public final class TextureRegionElement extends UiElement {

    /** A non-null binding selects the frame by ratio, otherwise ticks advance it. */
    public record Frames(int count, int stepU, int stepV, int ticks, String binding) {

        public static final int MAX_FRAMES = 256;
        public static final Frames STILL = new Frames(1, 0, 0, 1, null);

        public Frames {
            if (count < 1 || count > MAX_FRAMES || ticks < 1) {
                throw new IllegalArgumentException("Invalid animation parameters");
            }
        }

        public void validate(GuiTextures.Atlas atlas, int u, int v, UiBounds region) {
            // Fixed strides are monotone on each axis, so the endpoints bound every frame.
            atlas.requireRegion(u, v, region.width(), region.height());
            atlas.requireRegion(u + (count - 1L) * stepU, v + (count - 1L) * stepV, region.width(), region.height());
        }

        public int index(long tick, UiBindingSource source) {
            if (binding == null) {
                return Math.floorMod(tick / ticks, count);
            }

            return Math.min(count - 1, (int) (source.ratio(binding) * count));
        }
    }

    private final GuiTextures.Atlas atlas;
    private final int u, v;
    private final Frames frames;

    public TextureRegionElement(UiLayer layer, UiBounds bounds, GuiTextures.Atlas atlas, int u, int v) {
        this(layer, bounds, atlas, u, v, Frames.STILL);
    }

    public TextureRegionElement(UiLayer layer, UiBounds bounds, GuiTextures.Atlas atlas, int u, int v, Frames frames) {
        super(layer, bounds);
        frames.validate(atlas, u, v, bounds);
        this.atlas = atlas;
        this.u = u;
        this.v = v;
        this.frames = frames;
    }

    @Override
    public void draw(UiRenderContext context) {
        long frame = frames.index(context.tick(), context.bindings());
        atlas.draw(context.graphics(), 0, 0, Math.toIntExact(u + frame * frames.stepU()), Math.toIntExact(v + frame * frames.stepV()), bounds().width(), bounds().height());
    }
}
