package com.lw.modularmachine.menu.module;

import java.util.List;
import java.util.Objects;

/** Physical menu indices, independent of the visible window. All ends are exclusive. */
public record SlotPlan(List<Segment> segments) {

    public static final int MAX_SEGMENTS = 128;
    public static final int MAX_SLOTS = 65535;
    public static final Route NONE = new Route(0, 0, false);

    public record Route(int start, int end, boolean reverse) {

        public Route {
            if (start < 0 || end < start || end > MAX_SLOTS || start == end && (start != 0 || reverse)) {
                throw new IllegalArgumentException("Invalid shift-click range");
            }
        }
    }

    /** Slots in [writableEnd,end) can be extracted after a capacity reduction. */
    public record Segment(int start, int end, SlotSemantic semantic, int writableEnd, Route quickMove) {

        public Segment {
            Objects.requireNonNull(semantic);
            Objects.requireNonNull(quickMove);
            if (start < 0 || end <= start || end > MAX_SLOTS || writableEnd < start || writableEnd > end || quickMove.start() < end && quickMove.end() > start) {
                throw new IllegalArgumentException("Invalid slot segment");
            }
        }
    }

    public SlotPlan {
        if (segments.size() > MAX_SEGMENTS) {
            throw new IllegalArgumentException("Too many slot segments");
        }
        segments = List.copyOf(segments);
        int next = 0;
        for (Segment segment : segments) {
            if (segment.start() != next) {
                throw new IllegalArgumentException("Slot ranges must be contiguous and disjoint");
            }
            next = segment.end();
        }
        for (Segment segment : segments) {
            Route route = segment.quickMove();
            if (route.end() > next) {
                throw new IllegalArgumentException("Shift-click outside menu");
            }
            for (Segment target : segments) {
                if (Math.max(route.start(), target.writableEnd()) < Math.min(route.end(), target.end())) {
                    throw new IllegalArgumentException("Shift-click into read-only slots");
                }
            }
        }
    }

    public Segment segment(int slot) {
        for (var segment : segments) {
            if (slot >= segment.start() && slot < segment.end()) {
                return segment;
            }
        }
        throw new IndexOutOfBoundsException(slot);
    }

    public boolean writable(int slot) {
        return slot < segment(slot).writableEnd();
    }

    public static SlotPlan itemHatch(int slots, int writable, boolean input) {
        return machineFirst(slots, writable, input ? SlotSemantic.INPUT : SlotSemantic.OUTPUT);
    }

    public static SlotPlan machineFirst(int slots, int writable, SlotSemantic semantic) {
        var toHatch = new Route(0, writable, false);
        return new SlotPlan(List.of(
                new Segment(0, slots, semantic, writable, new Route(slots, slots + 36, true)),
                new Segment(slots, slots + 27, SlotSemantic.PLAYER_INVENTORY, slots + 27, toHatch),
                new Segment(slots + 27, slots + 36, SlotSemantic.PLAYER_HOTBAR, slots + 36, toHatch)));
    }
}
