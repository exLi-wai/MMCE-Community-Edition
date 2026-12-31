package com.lw.modularmachine.menu;

import com.lw.modularmachine.registry.MachineMenu;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.Holder;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.function.Supplier;

/** Vanilla bootstrap has no mod registration event. Supply a type only during menu construction. */
public final class TestMenuTypes {

    private TestMenuTypes() {}

    public static <M extends AbstractContainerMenu> M construct(MachineMenu<M> type, Supplier<M> factory) throws ReflectiveOperationException {
        MachineRegistries.prepareRegistration();
        var target = type.holder();
        var holder = DeferredHolder.class.getDeclaredField("holder");
        holder.setAccessible(true);
        var previous = holder.get(target);
        try {
            holder.set(target, Holder.direct(MenuType.GENERIC_9x1));
            return factory.get();
        } finally {
            holder.set(target, previous);
        }
    }
}
