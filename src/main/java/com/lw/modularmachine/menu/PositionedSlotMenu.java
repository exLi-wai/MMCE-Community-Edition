package com.lw.modularmachine.menu;

import java.util.Map;

/** Applies a validated visible slot map without changing menu indices or backing storage. */
public interface PositionedSlotMenu {

    /** Returns true when a gesture using the previous layout must be cancelled. */
    boolean positionSlots(Map<Integer, PlayerInventorySlots.Position> visible);
}
