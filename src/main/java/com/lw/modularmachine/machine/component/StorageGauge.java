package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;

import net.neoforged.neoforge.fluids.FluidStack;

/** Tank measurements for capture and the first tank shown in the hatch menu. */
public interface StorageGauge {

    int count();

    long amount();

    long capacity(int tank);

    Snapshot snapshot();

    /** Detached status packet data. Numeric menu polling does not copy a stack. */
    record Snapshot(long amount, long capacity, long transferLimit, FluidStack fluid, ChemicalStackData chemical) {

        public Snapshot {
            fluid = fluid.copy();
        }

        @Override
        public FluidStack fluid() {
            return fluid.copy();
        }
    }
}
