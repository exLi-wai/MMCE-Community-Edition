package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.machine.component.ItemStorageComponent.MenuInventory;

/** Exercise vanilla menu edits, including silent live-stack changes before a slot callback. */
public final class PortMenuFixtures {

    private PortMenuFixtures() {}

    public static void resizeFluidTank(ResourcePortComponent port, int capacity) {
        port.fluids().resize(port.resourceRevision(), 0, capacity);
    }

    public static MenuInventory menuSlots(ResourcePortComponent port) {
        return port.items().menuInventory();
    }
}
