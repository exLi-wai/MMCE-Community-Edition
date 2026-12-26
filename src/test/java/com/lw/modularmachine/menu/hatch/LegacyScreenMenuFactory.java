package com.lw.modularmachine.menu.hatch;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;

/** Supplies a local menu type for legacy hatch screen tests. */
public final class LegacyScreenMenuFactory {

    private LegacyScreenMenuFactory() {}

    public static LegacyHatchMenu create(LegacyHatchMenu.Kind kind, int id, Inventory inventory) {
        return kind.clientMenu(testType(), id, inventory);
    }

    @SuppressWarnings("unchecked")
    private static <T extends AbstractContainerMenu> MenuType<T> testType() {
        return (MenuType<T>) (MenuType<?>) MenuType.GENERIC_9x1;
    }
}
