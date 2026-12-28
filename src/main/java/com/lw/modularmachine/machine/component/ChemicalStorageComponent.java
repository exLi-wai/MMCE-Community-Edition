package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.StorageHost;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.storage.TransactionalChemicalTank;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.fluids.FluidStack;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * Physical chemical tanks. Optional platform handlers translate only the stack
 * representation.
 */
public final class ChemicalStorageComponent extends TankStorageComponent<ChemicalStackData> implements StorageGauge {

    private TransactionalChemicalTank[] tanks;
    private final TankView[] views;
    private final Predicate<ResourceLocation> knownChemical;

    public ChemicalStorageComponent(StorageHost host, String key, int count, long capacity, StorageAccess access) {
        this(host, key, count, capacity, access, null);
    }

    ChemicalStorageComponent(StorageHost host, String key, int count, long capacity, StorageAccess access, @Nullable IntFunction<ChemicalStackData> extraTank) {
        this(host, key, count, capacity, access, extraTank, ChemicalPlatform::contains);
    }

    ChemicalStorageComponent(StorageHost host, String key, int count, long capacity, StorageAccess access, @Nullable IntFunction<ChemicalStackData> extraTank, Predicate<ResourceLocation> knownChemical) {
        super(host, key, access, "chemical", count, extraTank);
        this.knownChemical = knownChemical;
        tanks = new TransactionalChemicalTank[count];
        Arrays.setAll(tanks, index -> new TransactionalChemicalTank(capacity, this::checkThread, this::beforeWrite, this::changed));
        views = new TankView[count];
        Arrays.setAll(views, TankView::new);
    }

    @Override
    public long amount() {
        return tanks[0].getAmount();
    }

    @Override
    public long capacity(int tank) {
        return tanks[tank].getCapacity();
    }

    @Override
    public Snapshot snapshot() {
        return new Snapshot(amount(), capacity(0), 0, FluidStack.EMPTY, tanks[0].getStack());
    }

    public TankView tank(int index) {
        return views[index];
    }

    /** A stable read-only handle across full loads. */
    public final class TankView {

        private final int index;

        private TankView(int index) {
            this.index = index;
        }

        public ChemicalStackData getStack() {
            return tanks[index].getStack();
        }

        public long getAmount() {
            return tanks[index].getAmount();
        }

        public long getCapacity() {
            return tanks[index].getCapacity();
        }

        public boolean isEmpty() {
            return tanks[index].isEmpty();
        }

        public long simulateFill(ChemicalStackData stack) {
            return tanks[index].fill(stack, true);
        }
    }

    @Override
    public boolean inTransaction() {
        for (var tank : tanks) {
            if (tank.isInTransaction()) {
                return true;
            }
        }
        return false;
    }

    public ResourceStartLeases.ChemicalStartLease acquire(long expectedRevision, int index) {
        requireRevision(expectedRevision);
        return leases.chemical(tanks[index].acquire());
    }

    public int exposedTanks() {
        return available() ? count() : 0;
    }

    public boolean acceptsInput(int index) {
        return access.acceptsInput() && index >= 0 && index < exposedTanks();
    }

    public long insert(int index, ChemicalStackData stack, boolean simulate) {
        return acceptsInput(index) && canTransfer() ? tanks[index].fill(stack, simulate) : 0;
    }

    public ChemicalStackData extract(int index, long amount, boolean simulate) {
        return access.allowsOutput() && index >= 0 && index < count() && canTransfer() ? tanks[index]
                .drain(amount, simulate) : ChemicalStackData.EMPTY;
    }

    @Override
    CompoundTag writeTank(int index, HolderLookup.Provider registries) {
        return tanks[index].save();
    }

    @Override
    ChemicalStackData decodeTank(CompoundTag data, HolderLookup.Provider registries) {
        var saved = ChemicalStackData.load(data);
        if (!saved.isEmpty() && !knownChemical.test(saved.chemical())) {
            throw new IllegalArgumentException("Unavailable saved chemical");
        }
        return saved;
    }

    @Override
    Runnable prepareTanks(List<ChemicalStackData> contents) {
        var prepared = new TransactionalChemicalTank[count()];
        Arrays.setAll(prepared, index -> new TransactionalChemicalTank(
                tanks[index].getCapacity(), this::checkThread, this::beforeWrite, this::changed, contents.get(index)));
        return () -> tanks = prepared;
    }
}
