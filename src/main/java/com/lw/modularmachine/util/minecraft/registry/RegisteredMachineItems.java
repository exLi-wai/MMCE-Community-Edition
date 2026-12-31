package com.lw.modularmachine.util.minecraft.registry;

import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/**
 * Internal registered-machine identity queries, available after registration.
 * Missing identities stay empty; callers own any generic-controller fallback.
 */
public final class RegisteredMachineItems {

    private RegisteredMachineItems() {}

    public static Optional<MachineControllerBlock> controllerBlock(ResourceLocation machine) {
        var id = MachineRegistries.controllerId(machine);
        return Optional.ofNullable(MachineRegistries.DEDICATED_CONTROLLERS.get(id)).map(entry -> entry.get());
    }

    public static Optional<FactoryControllerBlock> factoryBlock(ResourceLocation machine) {
        var id = MachineRegistries.factoryId(machine);
        return Optional.ofNullable(MachineRegistries.DEDICATED_FACTORIES.get(id)).map(entry -> entry.get());
    }

    /**
     * Returns a fresh stack of the independently registered ordinary controller.
     */
    public static ItemStack controller(ResourceLocation machine) {
        return controllerBlock(machine).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** Returns a fresh stack of the independently registered factory controller. */
    public static ItemStack factory(ResourceLocation machine) {
        return factoryBlock(machine).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    /** The blueprint identity comes from registration, never from item data. */
    public static ItemStack blueprint(ResourceLocation machine) {
        var registered = MachineRegistries.BLUEPRINTS.get(machine);
        return registered == null ? ItemStack.EMPTY : registered.get().getDefaultInstance();
    }
}
