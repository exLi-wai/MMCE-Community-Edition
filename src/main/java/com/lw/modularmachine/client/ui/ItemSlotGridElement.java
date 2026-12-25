package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.port.MachinePortMenu;

import java.util.Map;

/** Semantic slot numbers remain stable when a grid moves, scrolls or leaves the active tab. */
public final class ItemSlotGridElement extends UiElement {

    private final SlotPlan.Segment segment;
    private final SlotGrid grid;
    private final boolean frames;
    private final boolean legacyWindow;

    public ItemSlotGridElement(UiBounds bounds, SlotPlan plan, SlotPlan.Segment segment, int columns, boolean frames) {
        this(bounds, plan, segment, columns, frames, false);
    }

    ItemSlotGridElement(UiBounds bounds, SlotPlan plan, SlotPlan.Segment segment, int columns, boolean frames, boolean legacyWindow) {
        super(UiLayer.BEHIND_SLOTS, bounds);
        if (!plan.segments().contains(segment) || columns < 1) {
            throw new IllegalArgumentException("Invalid slot grid");
        }
        this.segment = segment;
        this.frames = frames;
        this.legacyWindow = legacyWindow;
        grid = new SlotGrid(1, 1, columns, Math.ceilDiv(segment.end() - segment.start(), columns));
    }

    @Override
    UiBounds placement(UiBindingSource bindings) {
        return legacyWindow ? bounds().move(0, -bindings.integer("port.scroll_row") * 18) : bounds();
    }

    public SlotPlan.Segment segment() {
        return segment;
    }

    public void positions(UiRoot.Placement placement, int left, int top, Map<Integer, MachinePortMenu.Position> result) {
        var bounds = placement.bounds();
        var clip = placement.clip() == null ? bounds : bounds.intersect(placement.clip());
        int start = Math.max(0, (clip.y() - bounds.y()) / 18) * grid.columns();
        int end = Math.min(segment.end() - segment.start(), Math.ceilDiv(clip.y() + clip.height() - bounds.y(), 18) * grid.columns());
        for (int i = start; i < end; i++) {
            var cell = grid.cellBounds(i);
            int x = bounds.x() + cell.left();
            int y = bounds.y() + cell.top();
            if (clip.contains(x, y) && clip.contains(x + 15, y + 15)) {
                result.put(segment.start() + i, new MachinePortMenu.Position(x - left, y - top));
            }
        }
    }

    @Override
    public void draw(UiRenderContext context) {
        if (!frames) {
            return;
        }
        for (int i = 0; i < segment.end() - segment.start(); i++) {
            var cell = grid.cellBounds(i);
            int x = cell.left(), y = cell.top();
            if (y + context.bounds().y() < -16 || y + context.bounds().y() > context.graphics().guiHeight()) {
                continue;
            }
            context.graphics().fill(x - 1, y - 1, x + 17, y + 17, 0xFFFFFFFF);
            context.graphics().fill(x - 1, y - 1, x + 16, y + 16, 0xFF373737);
            context.graphics().fill(x, y, x + 16, y + 16, 0xFF8B8B8B);
        }
    }
}
