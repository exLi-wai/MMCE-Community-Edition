package com.lw.modularmachine.menu.network;

import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;

/** Supplies a local menu type for screen tests without loading optional registries. */
public final class NetworkScreenMenuFactory {

    private NetworkScreenMenuFactory() {}

    public static NetworkHatchMenu hatch(int id, Inventory inventory, NetworkHatchBlockEntity hatch) {
        return new NetworkHatchMenu(testType(), id, inventory, hatch);
    }

    public static PatternProviderMenu provider(int id, Inventory inventory, PatternProviderBlockEntity provider) {
        return new PatternProviderMenu(testType(), id, inventory, provider);
    }

    @SuppressWarnings("unchecked")
    private static <T extends AbstractContainerMenu> MenuType<T> testType() {
        return (MenuType<T>) (MenuType<?>) MenuType.GENERIC_9x1;
    }
}
