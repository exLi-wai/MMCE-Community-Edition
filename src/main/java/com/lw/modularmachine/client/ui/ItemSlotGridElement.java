package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.screen.SlotGrid;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.util.client.gui.GuiTextures.SlotFrame;

import java.util.Map;

/** Semantic slot numbers remain stable when a grid moves, scrolls or leaves the active tab. */
public final class ItemSlotGridElement extends UiElement {

    private final SlotPlan.Segment segment;
    private final SlotGrid grid;
    private final SlotFrame frame;
    private final int count;

    ItemSlotGridElement(UiBounds bounds, SlotPlan plan, SlotPlan.Segment segment, int columns, SlotFrame frame) {
        super(UiLayer.BEHIND_SLOTS, bounds);
        if (!plan.segments().contains(segment)) {
            throw new IllegalArgumentException("Unknown slot segment");
        }
        this.segment = segment;
        this.frame = frame;
        count = segment.end() - segment.start();
        grid = SlotGrid.forCount(columns, count).requireFits(bounds.width(), bounds.height());
    }

    public void positions(UiRoot.Placement placement, int left, int top, Map<Integer, Position> result) {
        var bounds = placement.bounds();
        var clip = placement.clip() == null ? bounds : bounds.intersect(placement.clip());
        var visible = grid.visible(clip.y() - bounds.y(), clip.y() + clip.height() - bounds.y(), count);
        for (int i = visible.start(); i < visible.end(); i++) {
            var slot = grid.frameBounds(i);
            if (!clip.contains(bounds.x() + slot.left(), bounds.y() + slot.top()) || !clip.contains(bounds.x() + slot.right() - 1, bounds.y() + slot.bottom() - 1)) {
                continue;
            }
            var cell = grid.contentBounds(i);
            var position = new Position(bounds.x() + cell.left() - left, bounds.y() + cell.top() - top);
            if (result.putIfAbsent(segment.start() + i, position) != null) {
                throw new IllegalArgumentException("Duplicate slot placement");
            }
        }
    }

    @Override
    public void draw(UiRenderContext context) {
        if (frame == SlotFrame.PREPAINTED) {
            return;
        }
        int top = -context.bounds().y();
        var visible = grid.visible(top, top + context.graphics().guiHeight(), count);
        for (int i = visible.start(); i < visible.end(); i++) {
            frame.draw(context.graphics(), grid.frameBounds(i));
        }
    }
}
