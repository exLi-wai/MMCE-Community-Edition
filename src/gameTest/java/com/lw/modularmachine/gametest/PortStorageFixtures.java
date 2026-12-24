package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.machine.component.ResourcePortComponent;

import net.neoforged.neoforge.fluids.FluidStack;

public final class PortStorageFixtures {

    private PortStorageFixtures() {}

    public static void setFluid(ResourcePortComponent port, FluidStack stack) {
        setFluid(port, 0, stack);
    }

    public static void setFluid(ResourcePortComponent port, int index, FluidStack stack) {
        try (var lease = port.fluids().acquire(port.resourceRevision(), index)) {
            lease.replacePrepared(stack);
            lease.resolve(true);
            lease.publish();
        }
    }

    public static void setChemical(ResourcePortComponent port, ChemicalStackData stack) {
        var before = port.chemicalTank().getStack();
        try (var lease = port.chemicals().acquire(port.resourceRevision(), 0)) {
            if (!before.isEmpty() && !lease.drainExact(before) || !stack.isEmpty() && !lease.fillExact(stack)) {
                throw new IllegalStateException("Invalid chemical fixture");
            }
            lease.resolve(true);
            lease.publish();
        }
    }

    /** Set initial stock through the same full load as a saved hatch, without spending tick throughput. */
    public static void restoreEnergy(MachinePortBlockEntity port, long amount) {
        var registries = port.getLevel().registryAccess();
        var tag = port.saveWithoutMetadata(registries);
        var data = tag.getCompound(port.resources().energyStorage().nbtKey());
        data.putLong("energy", amount);
        data.remove("energy_fraction");
        port.loadWithComponents(tag, registries);
    }
}
