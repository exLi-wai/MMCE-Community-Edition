package com.lw.modularmachine.integration.grandpower;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.registry.MachineCapabilities;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

import dev.technici4n.grandpower.api.ILongEnergyStorage;
import dev.technici4n.grandpower.impl.NonLongWrapper;

/** Internal FE-unit bridge, loaded only after the GrandPower Mods gate. */
public final class GrandPowerEnergyIntegration {

    private GrandPowerEnergyIntegration() {}

    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        MachineCapabilities.registerPort(event, ILongEnergyStorage.BLOCK, ResourceType.ENERGY, resources -> new PortStorage(resources.energyStorage()));
    }

    public static ExternalEnergyStorage find(Level level, BlockPos pos, Direction side) {
        ILongEnergyStorage storage = level.getCapability(ILongEnergyStorage.BLOCK, pos, side);
        // GrandPower registers this int FE fallback for every block. It must not
        // outrank a real Flux capability or be advertised as native long transport.
        while (storage instanceof NonLongWrapper wrapper) {
            if (!(wrapper.storage() instanceof ILongEnergyStorage nativeStorage)) {
                return null;
            }
            storage = nativeStorage;
        }

        return storage == null ? null : new NeighborStorage(storage);
    }

    private record PortStorage(ExternalEnergyStorage storage) implements ILongEnergyStorage {

        @Override
        public long receive(long amount, boolean simulate) {
            return storage.receiveEnergy(amount, simulate);
        }

        @Override
        public long extract(long amount, boolean simulate) {
            return storage.extractEnergy(amount, simulate);
        }

        @Override
        public long getAmount() {
            return storage.stored();
        }

        @Override
        public long getCapacity() {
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

    private record NeighborStorage(ILongEnergyStorage storage) implements ExternalEnergyStorage {

        @Override
        public long receiveEnergy(long amount, boolean simulate) {
            return storage.receive(amount, simulate);
        }

        @Override
        public long extractEnergy(long amount, boolean simulate) {
            return storage.extract(amount, simulate);
        }

        @Override
        public long stored() {
            return storage.getAmount();
        }

        @Override
        public long capacity() {
            return storage.getCapacity();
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
