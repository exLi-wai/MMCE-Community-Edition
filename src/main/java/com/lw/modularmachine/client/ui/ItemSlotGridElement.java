package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import java.util.Map;

/** Semantic slot numbers remain stable when a grid moves, scrolls or leaves the active tab. */
public final class ItemSlotGridElement extends UiElement {

    private final SlotPlan.Segment segment;
    private final SlotGrid grid;
    private final boolean frames;
    private final GuiTextures.NineSlice slot;

    public ItemSlotGridElement(UiBounds bounds, SlotPlan plan, SlotPlan.Segment segment, int columns, boolean frames) {
        this(bounds, plan, segment, columns, frames, null);
    }

    ItemSlotGridElement(UiBounds bounds, SlotPlan plan, SlotPlan.Segment segment, int columns, boolean frames, GuiTextures.NineSlice slot) {
        super(UiLayer.BEHIND_SLOTS, bounds);
        if (!plan.segments().contains(segment) || columns < 1 || columns > bounds.width() / 18 || Math.ceilDiv(segment.end() - segment.start(), columns) > bounds.height() / 18) {
            throw new IllegalArgumentException("Invalid slot grid");
        }
        this.segment = segment;
        this.frames = frames;
        this.slot = slot;
        grid = new SlotGrid(1, 1, columns, Math.ceilDiv(segment.end() - segment.start(), columns));
    }

    public SlotPlan.Segment segment() {
        return segment;
    }

    public void positions(UiRoot.Placement placement, int left, int top, Map<Integer, Position> result) {
        var bounds = placement.bounds();
        var clip = placement.clip() == null ? bounds : bounds.intersect(placement.clip());
        int start = Math.max(0, (clip.y() - bounds.y()) / 18) * grid.columns();
        int end = Math.min(segment.end() - segment.start(), Math.ceilDiv(clip.y() + clip.height() - bounds.y(), 18) * grid.columns());
        for (int i = start; i < end; i++) {
            var cell = grid.cellBounds(i);
            int x = bounds.x() + cell.left();
            int y = bounds.y() + cell.top();
            if (clip.contains(x - 1, y - 1) && clip.contains(x + 16, y + 16)) {
                if (result.putIfAbsent(segment.start() + i, new Position(x - left, y - top)) != null) {
                    throw new IllegalArgumentException("Duplicate slot placement");
                }
            }
        }
    }

    @Override
    public void draw(UiRenderContext context) {
        if (!frames) {
            return;
        }
        int start = Math.max(0, -context.bounds().y() / 18) * grid.columns();
        int end = Math.min(segment.end() - segment.start(), Math.ceilDiv(context.graphics().guiHeight() - context.bounds().y(), 18) * grid.columns());
        for (int i = start; i < end; i++) {
            var cell = grid.cellBounds(i);
            int x = cell.left(), y = cell.top();
            if (slot != null) {
                GuiTextures.blitNineSlice(context.graphics(), slot, x - 1, y - 1, 18, 18);
                continue;
            }
            context.graphics().fill(x - 1, y - 1, x + 17, y + 17, 0xFFFFFFFF);
            context.graphics().fill(x - 1, y - 1, x + 16, y + 16, 0xFF373737);
            context.graphics().fill(x, y, x + 16, y + 16, 0xFF8B8B8B);
        }
    }
}
