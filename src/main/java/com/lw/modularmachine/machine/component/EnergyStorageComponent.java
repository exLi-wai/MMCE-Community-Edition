package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.StorageHost;
import com.lw.modularmachine.storage.energy.EnergyAmount;
import com.lw.modularmachine.storage.energy.ExternalEnergyStorage;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;

import java.math.BigInteger;
import java.util.Objects;

/**
 * One exact FE balance with a shared tick budget for FE and optional
 * long/fractional protocols.
 */
public final class EnergyStorageComponent extends StorageComponent implements IEnergyStorage, ExternalEnergyStorage, StorageComponent.ComparatorSource, StorageGauge {

    private final LongEnergyBuffer storage;
    private boolean accessActive;

    public EnergyStorageComponent(StorageHost host, String key, long capacity, long transfer, StorageAccess access) {
        super(host, key, access);
        storage = new LongEnergyBuffer(
                capacity,
                transfer,
                access.acceptsInput(),
                access.allowsOutput(),
                () -> owner().getLevel() == null ? 0L : owner().getLevel().getGameTime(),
                this::beforeWrite,
                this::changed);
    }

    @Override
    public int comparatorSignal() {
        return storageSignal(committedAmount(), capacity());
    }

    @Override
    public int count() {
        return 1;
    }

    @Override
    public long amount() {
        return committedAmount();
    }

    @Override
    public long capacity(int tank) {
        Objects.checkIndex(tank, 1);
        return capacity();
    }

    @Override
    public Snapshot snapshot() {
        return new Snapshot(amount(), capacity(0), transferLimit(), FluidStack.EMPTY, ChemicalStackData.EMPTY);
    }

    public long transferLimit() {
        return storage.transferLimit();
    }

    /**
     * Internal whole FE for structure checks and comparators, independent of
     * external transfer access.
     */
    public long committedAmount() {
        checkThread();
        return storage.committedAmount();
    }

    public long extractableNow() {
        return extractableAmount().floorLong();
    }

    public long receivableNow() {
        return receivableAmount().floorLong();
    }

    EnergyAmount extractableAmount() {
        checkThread();
        return storage.extractableAmount();
    }

    EnergyAmount receivableAmount() {
        checkThread();
        return storage.receivableAmount();
    }

    public boolean canTransferExactTo(EnergyStorageComponent target, long amount) {
        return capabilityAvailable() && target.capabilityAvailable() && storage.canTransferExactTo(target.storage, amount);
    }

    public boolean transferExactTo(EnergyStorageComponent target, long amount) {
        if (!canTransferExactTo(target, amount)) {
            return false;
        }
        long targetRevision = target.revision();
        try (var source = acquire(revision()); var destination = target.acquire(targetRevision)) {
            if (!source.extractExact(amount) || !destination.insertExact(amount)) {
                return false;
            }
            source.resolve(true);
            destination.resolve(true);
            source.publish();
            destination.publish();
            return true;
        }
    }

    @Override
    public boolean inTransaction() {
        return storage.isInTransaction();
    }

    public ResourceStartLeases.EnergyStartLease acquire(long expectedRevision) {
        requireRevision(expectedRevision);
        return leases.energy(storage.acquire());
    }

    @Override
    public long receiveEnergy(long amount, boolean simulate) {
        return transferCapabilityEnergy(EnergyAmount.of(Math.max(0, amount)), simulate, true, true).floorLong();
    }

    @Override
    public long extractEnergy(long amount, boolean simulate) {
        return transferCapabilityEnergy(EnergyAmount.of(Math.max(0, amount)), simulate, false, true).floorLong();
    }

    @Override
    public EnergyAmount receiveEnergyAmount(EnergyAmount amount, boolean simulate) {
        return transferCapabilityEnergy(amount, simulate, true, false);
    }

    @Override
    public EnergyAmount extractEnergyAmount(EnergyAmount amount, boolean simulate) {
        return transferCapabilityEnergy(amount, simulate, false, false);
    }

    @Override
    public long stored() {
        return exactStored().floorLong();
    }

    @Override
    public EnergyAmount exactStored() {
        checkThread();
        return capabilityAvailable() ? storage.exactStored() : EnergyAmount.ZERO;
    }

    @Override
    public long capacity() {
        return storage.capacity();
    }

    @Override
    public boolean canReceive() {
        checkThread();
        return capabilityAvailable() && access.acceptsInput();
    }

    @Override
    public boolean canExtract() {
        checkThread();
        return capabilityAvailable() && access.allowsOutput();
    }

    @Override
    public int receiveEnergy(int amount, boolean simulate) {
        return (int) receiveEnergy((long) amount, simulate);
    }

    @Override
    public int extractEnergy(int amount, boolean simulate) {
        return (int) extractEnergy((long) amount, simulate);
    }

    @Override
    public int getEnergyStored() {
        return (int) Math.min(Integer.MAX_VALUE, stored());
    }

    @Override
    public int getMaxEnergyStored() {
        return storage.getMaxEnergyStored();
    }

    private boolean capabilityAvailable() {
        return !accessActive && canTransfer();
    }

    private EnergyAmount transferCapabilityEnergy(EnergyAmount requested, boolean simulate, boolean receive, boolean wholeFe) {
        checkThread();
        if (!capabilityAvailable() || !(receive ? access.acceptsInput() : access.allowsOutput()) || requested.isZero()) {
            return EnergyAmount.ZERO;
        }
        EnergyAmount available = receive ? storage.receivableAmount() : storage.extractableAmount();
        EnergyAmount moved = requested.min(available);
        if (wholeFe) {
            moved = EnergyAmount.of(moved.floorLong());
        }
        if (simulate || moved.isZero()) {
            return moved;
        }
        accessActive = true;
        try (var lease = acquire(revision())) {
            if (!(receive ? lease.receiveExternalExact(moved) : lease.extractExternalExact(moved))) {
                throw new IllegalStateException("Energy capability allowance changed");
            }
            lease.resolve(true);
            lease.publish();
            return moved;
        } finally {
            accessActive = false;
        }
    }

    @Override
    void writeContents(CompoundTag data, HolderLookup.Provider registries) {
        data.putLong("energy", storage.stored());
        if (!storage.fraction().isZero()) {
            CompoundTag fraction = new CompoundTag();
            fraction.putString("numerator", storage.fraction().numerator().toString());
            fraction.putString("denominator", storage.fraction().denominator().toString());
            data.put("energy_fraction", fraction);
        }
    }

    @Override
    PreparedLoad prepareContents(CompoundTag data, HolderLookup.Provider registries) {
        if ((data.contains("energy") || data.contains("energy_fraction")) && !data.contains("energy", Tag.TAG_LONG)) {
            throw new IllegalArgumentException("Invalid saved energy amount");
        }
        long whole = data.getLong("energy");
        if (whole < 0) {
            throw new IllegalArgumentException("Negative saved energy amount");
        }
        EnergyAmount fraction = EnergyAmount.ZERO;
        if (data.contains("energy_fraction")) {
            if (!data.contains("energy_fraction", Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Invalid fractional energy tag");
            }
            CompoundTag saved = data.getCompound("energy_fraction");
            if (!saved.contains("numerator", Tag.TAG_STRING) || !saved.contains("denominator", Tag.TAG_STRING)) {
                throw new IllegalArgumentException("Invalid fractional energy value");
            }
            fraction = new EnergyAmount(
                    new BigInteger(saved.getString("numerator")),
                    new BigInteger(saved.getString("denominator")));
            if (fraction.compareTo(EnergyAmount.of(1)) >= 0) {
                throw new IllegalArgumentException("Energy fraction is not below one FE");
            }
        }
        var remainder = fraction;
        return new PreparedLoad(() -> {
            storage.loadPreservingExcess(whole);
            storage.loadFraction(remainder);
        });
    }
}
