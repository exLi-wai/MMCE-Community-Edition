package com.lw.modularmachine.integration.fluxnetworks;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.registry.MachineCapabilities;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import sonar.fluxnetworks.api.FluxCapabilities;
import sonar.fluxnetworks.api.energy.IFNEnergyStorage;

/** Internal FE-unit bridge, loaded only after the Flux Networks Mods gate. */
public final class FluxNetworksEnergyIntegration {

    private FluxNetworksEnergyIntegration() {}

    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        MachineCapabilities.registerPort(
                event,
                FluxCapabilities.BLOCK,
                ResourceType.ENERGY,
                resources -> new PortStorage(resources.energyStorage()));
    }

    public static ExternalEnergyStorage find(Level level, BlockPos pos, Direction side) {
        var storage = level.getCapability(FluxCapabilities.BLOCK, pos, side);

        return storage == null ? null : new NeighborStorage(storage);
    }

    private record PortStorage(ExternalEnergyStorage storage) implements IFNEnergyStorage {

        @Override
        public long receiveEnergyL(long amount, boolean simulate) {
            return storage.receiveEnergy(amount, simulate);
        }

        @Override
        public long extractEnergyL(long amount, boolean simulate) {
            return storage.extractEnergy(amount, simulate);
        }

        @Override
        public long getEnergyStoredL() {
            return storage.stored();
        }

        @Override
        public long getMaxEnergyStoredL() {
            return storage.capacity();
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

    private record NeighborStorage(IFNEnergyStorage storage) implements ExternalEnergyStorage {

        @Override
        public long receiveEnergy(long amount, boolean simulate) {
            return storage.receiveEnergyL(amount, simulate);
        }

        @Override
        public long extractEnergy(long amount, boolean simulate) {
            return storage.extractEnergyL(amount, simulate);
        }

        @Override
        public long stored() {
            return storage.getEnergyStoredL();
        }

        @Override
        public long capacity() {
            return storage.getMaxEnergyStoredL();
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
