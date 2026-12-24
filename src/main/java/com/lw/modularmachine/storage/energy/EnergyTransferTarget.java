package com.lw.modularmachine.storage.energy;

/**
 * Internal selected neighbor protocol; results are actual FE, never a
 * remainder.
 */
public interface EnergyTransferTarget {

    EnergyAmount receiveEnergyAmount(EnergyAmount amount, boolean simulate);

    EnergyAmount extractEnergyAmount(EnergyAmount amount, boolean simulate);

    boolean canReceive();

    boolean canExtract();
}
