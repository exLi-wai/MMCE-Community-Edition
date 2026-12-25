package com.lw.modularmachine.integration.kubejs.gui;

import com.lw.modularmachine.api.client.gui.GuiDrawContext;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.util.client.gui.GuiPanelDraw;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiCanvas.*;

/** Per mounted window. All four layers share a budget, and only validated commands reach the renderer. */
final class KubeJSGuiRenderer {

    private final Map<GuiTextures.Atlas, Boolean> textures = new HashMap<>();
    private long frameId = -1;
    private int remaining;

    void draw(GuiDrawContext frame, GuiPlan.Rect area, KubeJSGuiState state, GuiPlan.Draw draw) {
        if (frameId != frame.frameId()) {
            frameId = frame.frameId();
            remaining = MAX_COMMANDS;
        }
        if (remaining == 0) {
            return;
        }
        var canvas = new KubeJSGuiCanvas(area, remaining);
        try {
            draw.callback().accept(state, canvas);
            var commands = canvas.finish();
            for (var command : commands) {
                if (command instanceof Image image) {
                    check(image.source());
                }
            }
            paint(frame, area, commands);
        } finally {
            // Aborted batches still consume the frame budget.
            remaining = canvas.close();
        }
    }

    private void check(GuiPlan.Slice image) {
        var atlas = new GuiTextures.Atlas(image.id(), image.atlas().width(), image.atlas().height());
        var valid = textures.get(atlas);
        if (valid == null && textures.size() < 32) {
            textures.put(atlas, false);
            UiTemplateLoader.INSTANCE.checkTexture(atlas);
            textures.put(atlas, true);
        } else if (!Boolean.TRUE.equals(valid)) {
            throw new IllegalArgumentException("Invalid or excessive GUI canvas textures");
        }
    }

    private static void paint(GuiDrawContext frame, GuiPlan.Rect area, List<Command> commands) {
        for (var command : commands) {
            switch (command) {
                case Empty ignored -> {}
                case Fill fill -> {
                    var box = fill.bounds();
                    int right = box.x() + box.width(), bottom = box.y() + box.height();
                    if (fill.from() == fill.to()) {
                        frame.graphics().fill(box.x(), box.y(), right, bottom, fill.from());
                    } else {
                        frame.graphics().fillGradient(box.x(), box.y(), right, bottom, fill.from(), fill.to());
                    }
                }
                case Image image -> {
                    var box = image.bounds();
                    var slice = image.source();
                    var source = slice.source();
                    var texture = new GuiTextures.NineSlice(slice.id(), source.x(), source.y(), source.width(), source.height(),
                            slice.atlas().width(), slice.atlas().height(), slice.border());
                    GuiTextures.blitNineSlice(frame.graphics(), texture, box.x(), box.y(), box.width(), box.height());
                }
                case Label label -> GuiPanelDraw.clipped(frame.graphics(), new ScreenRectangle(0, 0, area.width(), area.height()), () -> {
                    frame.graphics().drawString(frame.font(), label.text(), label.origin().x(), label.origin().y(), label.color(), false);
                });
                case Tip tip -> frame.tooltip(Component.literal(tip.text()));
            }
        }
    }
}
