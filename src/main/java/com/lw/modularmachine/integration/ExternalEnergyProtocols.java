package com.lw.modularmachine.integration;

import com.lw.modularmachine.integration.fluxnetworks.FluxNetworksEnergyIntegration;
import com.lw.modularmachine.integration.grandpower.GrandPowerEnergyIntegration;
import com.lw.modularmachine.integration.mekanism.MekanismEnergyIntegration;
import com.lw.modularmachine.storage.energy.EnergyTransferTarget;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * Internal capability selection. A present protocol owns the entire attempt,
 * even when it refuses.
 */
public final class ExternalEnergyProtocols {

    private ExternalEnergyProtocols() {}

    public static EnergyTransferTarget find(Level level, BlockPos pos, Direction side) {
        if (Mods.MEKANISM.isLoaded()) {
            var storage = MekanismEnergyIntegration.find(level, pos, side);
            if (storage != null) {
                return storage;
            }
        }
        if (Mods.GRAND_POWER.isLoaded()) {
            var storage = GrandPowerEnergyIntegration.find(level, pos, side);
            if (storage != null) {
                return storage;
            }
        }
        if (Mods.FLUX_NETWORKS.isLoaded()) {
            var storage = FluxNetworksEnergyIntegration.find(level, pos, side);
            if (storage != null) {
                return storage;
            }
        }
        var storage = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, side);
        return storage == null ? null : new ForgeStorage(storage);
    }

    private record ForgeStorage(IEnergyStorage storage) implements ExternalEnergyStorage {

        @Override
        public long receiveEnergy(long amount, boolean simulate) {
            return storage.receiveEnergy((int) Math.max(0, Math.min(Integer.MAX_VALUE, amount)), simulate);
        }

        @Override
        public long extractEnergy(long amount, boolean simulate) {
            return storage.extractEnergy((int) Math.max(0, Math.min(Integer.MAX_VALUE, amount)), simulate);
        }

        @Override
        public long stored() {
            return storage.getEnergyStored();
        }

        @Override
        public long capacity() {
            return storage.getMaxEnergyStored();
        }

        @Override
        public boolean canReceive() {
            return storage.canReceive();
        }

        @Override
        public boolean canExtract() {
            return storage.canExtract();
        }
    }
}
