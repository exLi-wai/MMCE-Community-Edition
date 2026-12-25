package com.lw.modularmachine.integration.kubejs.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static com.lw.modularmachine.integration.kubejs.gui.GuiPlan.*;

/** Local pixels only. No command is painted until the entire callback succeeds. */
public final class KubeJSGuiCanvas {

    static final int MAX_COMMANDS = 64;

    sealed interface Command {}

    record Fill(Rect bounds, int from, int to) implements Command {}

    record Label(Rect origin, String text, int color) implements Command {}

    record Image(Rect bounds, Slice source) implements Command {}

    record Tip(String text) implements Command {}

    private final GuiScope scope = new GuiScope();
    private final List<Command> commands = new ArrayList<>();
    private final Rect area;
    private int remaining;

    KubeJSGuiCanvas(Rect area, int remaining) {
        this.area = area;
        this.remaining = remaining;
    }

    private Rect local(Number x, Number y, Number width, Number height) {
        var bounds = rect(x, y, width, height);
        bounds.inside(area);
        return bounds;
    }

    private void add(Supplier<Command> factory) {
        scope.change(() -> {
            if (remaining == 0) {
                throw new IllegalArgumentException("GUI frame command budget exceeded");
            }
            remaining--;
            commands.add(factory.get());
        });
    }

    public void rectangle(Number x, Number y, Number width, Number height, Number argb) {
        gradient(x, y, width, height, argb, argb);
    }

    public void gradient(Number x, Number y, Number width, Number height, Number from, Number to) {
        add(() -> new Fill(local(x, y, width, height), color(from), color(to)));
    }

    public void text(Number x, Number y, String text, Number argb) {
        add(() -> new Label(local(x, y, 1, 1), GuiPlan.text(text), color(argb)));
    }

    public void texture(Number x, Number y, Number width, Number height, String path, Number atlasWidth, Number atlasHeight, Number u, Number v) {
        nineSlice(x, y, width, height, path, atlasWidth, atlasHeight, u, v, width, height, 0);
    }

    public void nineSlice(Number x, Number y, Number width, Number height, String path, Number atlasWidth, Number atlasHeight, Number u, Number v, Number sourceWidth, Number sourceHeight, Number border) {
        add(() -> new Image(local(x, y, width, height), slice(path, atlasWidth, atlasHeight, u, v, sourceWidth, sourceHeight, border)));
    }

    public void progress(Number x, Number y, Number width, Number height, Number ratio, Number argb) {
        add(() -> {
            var bounds = local(x, y, width, height);
            double fraction = ratio.doubleValue();
            if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1) {
                throw new IllegalArgumentException("Invalid GUI progress ratio");
            }
            int pixels = (int) (bounds.width() * fraction);
            int tint = color(argb);
            return pixels == 0 ? Empty.INSTANCE : new Fill(new Rect(bounds.x(), bounds.y(), pixels, bounds.height()), tint, tint);
        });
    }

    enum Empty implements Command {
        INSTANCE
    }

    public void tooltip(String text) {
        add(() -> new Tip(GuiPlan.text(text)));
    }

    List<Command> finish() {
        if (!scope.seal()) {
            throw new IllegalArgumentException("Invalid GUI drawing");
        }
        return List.copyOf(commands);
    }

    int close() {
        scope.close();
        commands.clear();
        return remaining;
    }
}
