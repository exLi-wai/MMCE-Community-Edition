package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Centered, single-panel candidate. Validate every grid, including those initially hidden, before publishing slots. */
public class ContainerUiAssembler {

    private final UiBlueprint blueprint;
    private final AbsoluteLayer panel;
    private final UiRoot root;
    private final List<UiBounds> occupied = new ArrayList<>();

    public ContainerUiAssembler(UiBlueprint blueprint, UiBounds defaults, GuiTextures.Atlas atlas, int width, int height, UiBindingSource bindings) {
        if (blueprint.layout() == UiBlueprint.Layout.TABS) {
            throw new IllegalArgumentException("This window has no channel tabs");
        }
        this.blueprint = blueprint;
        var window = blueprint.sizeOr(defaults);
        panel = new AbsoluteLayer(window.move((width - window.width()) / 2, (height - window.height()) / 2), false);
        root = new UiRoot(panel, bindings, (module, action, bytes) -> {});
        if (builtIn()) {
            panel.add(new TextureRegionElement(UiLayer.BACKGROUND, window, atlas, 0, 0));
        } else {
            blueprint.mountBackground(panel, window);
        }
    }

    public boolean builtIn() {
        return blueprint == UiBlueprint.DEFAULT;
    }

    public void playerSlots(SlotPlan plan, int firstPlayer, int playerX) {
        int x = playerX - 1;
        int height = panel.bounds().height();
        grid("player.inventory", new UiBounds(x, height - 83, 162, 54), plan, firstPlayer, 9);
        grid("player.hotbar", new UiBounds(x, height - 25, 162, 18), plan, firstPlayer + 27, 9);
    }

    public void grid(String id, UiBounds fallback, SlotPlan plan, int firstSlot, int columns) {
        var area = reserve(id, fallback);
        var rule = rule(id);
        panel.add(new ItemSlotGridElement(area, plan, plan.segment(firstSlot), rule.columns() == 0 ? columns : rule.columns(),
                !builtIn(), slotStyle()).visibleWhen(rule.visible()));
    }

    public GuiTextures.NineSlice slotStyle() {
        return blueprint.style().slot();
    }

    /** Virtual resource grids and physical slots must never share a hit area, even when initially hidden. */
    public UiBounds reserve(String id, UiBounds fallback) {
        var area = place(id, fallback);
        if (!available(area)) {
            throw new IllegalArgumentException("Overlapping slot grids");
        }
        occupied.add(area);
        return area;
    }

    public boolean available(UiBounds area) {
        for (var other : occupied) {
            var overlap = area.intersect(other);
            if (overlap.width() != 0 && overlap.height() != 0) {
                return false;
            }
        }
        return true;
    }

    public void draw(String id, UiBounds fallback, UiLayer layer, Consumer<UiRenderContext> paint) {
        var rule = rule(id);
        panel.add(new CustomDrawElement(rule.layerOr(layer), place(id, fallback), paint).visibleWhen(rule.visible()));
    }

    public UiBounds place(String id, UiBounds fallback) {
        var window = panel.bounds();
        return rule(id).place(fallback, window.width(), blueprint.style().padding()).requireInside(window.width(), window.height());
    }

    public UiBlueprint.Rule rule(String id) {
        return blueprint.rule(id);
    }

    public AbsoluteLayer panel() {
        return panel;
    }

    public UiRoot root() {
        return root;
    }
}
