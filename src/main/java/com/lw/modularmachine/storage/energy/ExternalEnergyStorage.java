package com.lw.modularmachine.storage.energy;

/**
 * Internal external-transfer view. Every amount uses FE, including fractional
 * settlement.
 */
public interface ExternalEnergyStorage extends EnergyTransferTarget {

    long receiveEnergy(long amount, boolean simulate);

    long extractEnergy(long amount, boolean simulate);

    long stored();

    long capacity();

    boolean canReceive();

    boolean canExtract();

    default EnergyAmount exactStored() {
        return EnergyAmount.of(stored());
    }

    default EnergyAmount receiveEnergyAmount(EnergyAmount amount, boolean simulate) {
        return EnergyAmount.of(receiveEnergy(amount.floorLong(), simulate));
    }

    default EnergyAmount extractEnergyAmount(EnergyAmount amount, boolean simulate) {
        return EnergyAmount.of(extractEnergy(amount.floorLong(), simulate));
    }
}
