package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.machine.component.ItemStorageComponent.MenuInventory;

/** Exercise vanilla menu edits, including silent live-stack changes before a slot callback. */
public final class HatchMenuFixtures {

    private HatchMenuFixtures() {}

    public static void resizeFluidTank(ResourceHatchComponent hatch, int capacity) {
        hatch.fluids().resize(hatch.resourceRevision(), 0, capacity);
    }

    public static MenuInventory menuSlots(ResourceHatchComponent hatch) {
        return hatch.items().menuInventory();
    }
}
