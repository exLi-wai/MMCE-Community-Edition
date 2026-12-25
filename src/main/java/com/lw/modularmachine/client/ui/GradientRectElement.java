package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingSource;

import com.mojang.math.Axis;

public final class GradientRectElement extends UiElement {

    public record Colors(int from, int to) {}

    private final boolean horizontal;
    private final Colors normal;
    private final Colors active;
    private final UiBindingPredicate condition;

    public GradientRectElement(UiLayer layer, UiBounds bounds, int color) {
        this(layer, bounds, false, new Colors(color, color), new Colors(color, color), UiBindingPredicate.ALWAYS);
    }

    public GradientRectElement(UiLayer layer, UiBounds bounds, boolean horizontal, Colors normal, Colors active, UiBindingPredicate condition) {
        super(layer, bounds);
        this.horizontal = horizontal;
        this.normal = normal;
        this.active = active;
        this.condition = condition;
    }

    public Colors colors(UiBindingSource source) {
        return condition.test(source) ? active : normal;
    }

    @Override
    public void draw(UiRenderContext context) {
        var colors = colors(context.bindings());
        int width = bounds().width(), height = bounds().height();
        var graphics = context.graphics();
        if (colors.from() == colors.to()) {
            graphics.fill(0, 0, width, height, colors.from());
        } else if (horizontal) {
            graphics.pose().translate(0, height, 0);
            graphics.pose().mulPose(Axis.ZN.rotationDegrees(90));
            graphics.fillGradient(0, 0, height, width, colors.from(), colors.to());
        } else {
            graphics.fillGradient(0, 0, width, height, colors.from(), colors.to());
        }
    }
}
