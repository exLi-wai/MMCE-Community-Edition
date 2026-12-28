package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.StorageHost;
import com.lw.modularmachine.storage.TransactionalFluidTank;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Each capability operation uses one physical tank. Prefer topping up an
 * existing fluid.
 */
public final class FluidStorageComponent extends TankStorageComponent<FluidStack> implements IFluidHandler, StorageComponent.ComparatorSource, StorageGauge {

    private TransactionalFluidTank[] tanks;
    private final TankView[] views;

    public FluidStorageComponent(StorageHost host, String key, int count, int capacity, StorageAccess access) {
        this(host, key, count, capacity, access, null);
    }

    FluidStorageComponent(StorageHost host, String key, int count, int capacity, StorageAccess access, @Nullable IntFunction<FluidStack> extraTank) {
        super(host, key, access, "fluid", count, extraTank);
        if (capacity <= 0) {
            throw new IllegalArgumentException("Invalid fluid capacity");
        }
        tanks = new TransactionalFluidTank[count];
        Arrays.setAll(tanks, index -> new TransactionalFluidTank(capacity, this::checkThread, this::beforeWrite, this::changed));
        views = new TankView[count];
        Arrays.setAll(views, TankView::new);
    }

    void resize(long expectedRevision, int index, int capacity) {
        requireRevision(expectedRevision);
        if (capacity <= 0) {
            throw new IllegalArgumentException("Invalid fluid capacity");
        }
        tanks[index].setCapacity(capacity);
    }

    @Override
    public int comparatorSignal() {
        return storageSignal(tanks[0].committedAmount(), tanks[0].getCapacity());
    }

    @Override
    public long amount() {
        return tanks[0].getFluidAmount();
    }

    @Override
    public long capacity(int tank) {
        return tanks[tank].getCapacity();
    }

    @Override
    public Snapshot snapshot() {
        return new Snapshot(amount(), capacity(0), 0, tanks[0].getFluid(), ChemicalStackData.EMPTY);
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

        public FluidStack getFluid() {
            return tanks[index].getFluid().copy();
        }

        public int getFluidAmount() {
            return tanks[index].getFluidAmount();
        }

        public int getCapacity() {
            return tanks[index].getCapacity();
        }

        public boolean isEmpty() {
            return tanks[index].isEmpty();
        }

        int getSpace() {
            return tanks[index].getSpace();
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

    public ResourceStartLeases.FluidStartLease acquire(long expectedRevision, int index) {
        requireRevision(expectedRevision);
        return leases.fluid(tanks[index].acquire());
    }

    @Override
    public int getTanks() {
        return available() ? count() : 0;
    }

    @Override
    public FluidStack getFluidInTank(int index) {
        return available() ? views[index].getFluid() : FluidStack.EMPTY;
    }

    @Override
    public int getTankCapacity(int index) {
        return tanks[index].getCapacity();
    }

    @Override
    public boolean isFluidValid(int index, FluidStack stack) {
        return access.acceptsInput() && available() && tanks[index].isFluidValid(0, stack);
    }

    /** Handheld containers can both empty and refill an ordinary hatch, regardless of pipe direction. */
    public boolean interact(Player player, InteractionHand hand) {
        if (count() != 1 || !canTransfer() || player.level() != owner().getLevel() || player.isSpectator()) {
            return false;
        }
        return FluidUtil.interactWithFluidHandler(player, hand, new IFluidHandler() {

            @Override
            public int getTanks() {
                return FluidStorageComponent.this.getTanks();
            }

            @Override
            public FluidStack getFluidInTank(int index) {
                return FluidStorageComponent.this.getFluidInTank(index);
            }

            @Override
            public int getTankCapacity(int index) {
                return FluidStorageComponent.this.getTankCapacity(index);
            }

            @Override
            public boolean isFluidValid(int index, FluidStack stack) {
                return available() && tanks[index].isFluidValid(0, stack);
            }

            @Override
            public int fill(FluidStack stack, FluidAction action) {
                return canTransfer() ? tanks[0].fill(stack, action) : 0;
            }

            @Override
            public FluidStack drain(FluidStack stack, FluidAction action) {
                return canTransfer() ? tanks[0].drain(stack, action) : FluidStack.EMPTY;
            }

            @Override
            public FluidStack drain(int amount, FluidAction action) {
                return canTransfer() ? tanks[0].drain(amount, action) : FluidStack.EMPTY;
            }
        });
    }

    @Override
    public int fill(FluidStack stack, FluidAction action) {
        if (!access.acceptsInput() || !canTransfer()) {
            return 0;
        }
        TransactionalFluidTank empty = null;
        for (var tank : tanks) {
            if (tank.isEmpty()) {
                if (empty == null && tank.isFluidValid(0, stack)) {
                    empty = tank;
                }
            } else if (FluidStack.isSameFluidSameComponents(tank.getFluid(), stack) && tank.getSpace() > 0) {
                return tank.fill(stack, action);
            }
        }
        return empty == null ? 0 : empty.fill(stack, action);
    }

    @Override
    public FluidStack drain(FluidStack stack, FluidAction action) {
        if (access.allowsOutput() && canTransfer()) {
            for (var tank : tanks) {
                if (!tank.isEmpty() && FluidStack.isSameFluidSameComponents(tank.getFluid(), stack)) {
                    return tank.drain(stack, action);
                }
            }
        }
        return FluidStack.EMPTY;
    }

    @Override
    public FluidStack drain(int amount, FluidAction action) {
        if (access.allowsOutput() && canTransfer()) {
            for (var tank : tanks) {
                if (!tank.isEmpty()) {
                    return tank.drain(amount, action);
                }
            }
        }
        return FluidStack.EMPTY;
    }

    @Override
    CompoundTag writeTank(int index, HolderLookup.Provider registries) {
        return tanks[index].writeToNBT(registries, new CompoundTag());
    }

    @Override
    FluidStack decodeTank(CompoundTag data, HolderLookup.Provider registries) {
        if (data.isEmpty()) {
            return FluidStack.EMPTY;
        }
        if (!data.contains("Fluid", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid saved fluid");
        }
        return FluidStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), data.getCompound("Fluid"))
                .getOrThrow(IllegalArgumentException::new);
    }

    @Override
    Runnable prepareTanks(List<FluidStack> contents) {
        var prepared = new TransactionalFluidTank[count()];
        Arrays.setAll(prepared, index -> new TransactionalFluidTank(
                tanks[index].getCapacity(), this::checkThread, this::beforeWrite, this::changed, contents.get(index)));
        return () -> tanks = prepared;
    }
}
