package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

public final class HatchStorageFixtures {

    private HatchStorageFixtures() {}

    public static void fillItemSlots(MachineHatchBlockEntity hatch, ItemStack stack) {
        var inventory = hatch.resources().inventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            inventory.setStackInSlot(slot, stack.copy());
        }
    }

    public static void setFluid(ResourceHatchComponent hatch, FluidStack stack) {
        setFluid(hatch, 0, stack);
    }

    public static void setFluid(ResourceHatchComponent hatch, int index, FluidStack stack) {
        try (var lease = hatch.fluids().acquire(hatch.resourceRevision(), index)) {
            lease.replacePrepared(stack);
            lease.resolve(true);
            lease.publish();
        }
    }

    public static void setChemical(ResourceHatchComponent hatch, ChemicalStackData stack) {
        var before = hatch.chemicalTank().getStack();
        try (var lease = hatch.chemicals().acquire(hatch.resourceRevision(), 0)) {
            if (!before.isEmpty() && !lease.drainExact(before) || !stack.isEmpty() && !lease.fillExact(stack)) {
                throw new IllegalStateException("Invalid chemical fixture");
            }
            lease.resolve(true);
            lease.publish();
        }
    }

    /** Set initial stock through the same full load as a saved hatch, without spending tick throughput. */
    public static void restoreEnergy(MachineHatchBlockEntity hatch, long amount) {
        var registries = hatch.getLevel().registryAccess();
        var tag = hatch.saveWithoutMetadata(registries);
        var data = tag.getCompound(hatch.resources().energyStorage().nbtKey());
        data.putLong("energy", amount);
        data.remove("energy_fraction");
        hatch.loadWithComponents(tag, registries);
    }
}
