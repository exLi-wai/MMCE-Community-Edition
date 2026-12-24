package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.storage.TransactionalChemicalTank;
import com.lw.modularmachine.storage.TransactionalFluidTank;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;
import com.lw.modularmachine.storage.energy.EnergyAmount;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.Objects;

/**
 * Resolves leases acquired from physical stores and publishes changes only
 * after the enclosing recipe transaction has resolved every participant.
 */
public final class ResourceStartLeases {

    private final Runnable threadCheck;
    private final Runnable incrementRevision;
    private final Runnable publishChange;

    ResourceStartLeases(Runnable threadCheck, Runnable incrementRevision, Runnable publishChange) {
        this.threadCheck = Objects.requireNonNull(threadCheck);
        this.incrementRevision = Objects.requireNonNull(incrementRevision);
        this.publishChange = Objects.requireNonNull(publishChange);
    }

    ItemStartLease item(TransactionalItemStackHandler.Lease storage) {
        return new ItemStartLease(storage, threadCheck, incrementRevision, publishChange);
    }

    EnergyStartLease energy(LongEnergyBuffer.Lease storage) {
        return new EnergyStartLease(storage, threadCheck, incrementRevision, publishChange);
    }

    FluidStartLease fluid(TransactionalFluidTank.Lease storage) {
        return new FluidStartLease(storage, threadCheck, incrementRevision, publishChange);
    }

    ChemicalStartLease chemical(TransactionalChemicalTank.Lease storage) {
        return new ChemicalStartLease(storage, threadCheck, incrementRevision, publishChange);
    }

    public abstract static class StartLease implements AutoCloseable {

        private final Runnable threadCheck;
        private final Runnable incrementRevision;
        private final Runnable publishChange;
        private boolean resolved;
        private boolean modified;
        private boolean pendingNotification;

        private StartLease(Runnable threadCheck, Runnable incrementRevision, Runnable publishChange) {
            this.threadCheck = threadCheck;
            this.incrementRevision = incrementRevision;
            this.publishChange = publishChange;
        }

        final void requireOpen() {
            threadCheck.run();
            if (resolved) {
                throw new IllegalStateException("Resolved storage lease");
            }
        }

        final boolean changed(boolean success) {
            modified |= success;
            return success;
        }

        abstract void resolveStorage(boolean commit);

        public final void resolve(boolean commit) {
            requireOpen();
            resolveStorage(commit);
            resolved = true;
            if (commit && modified) {
                incrementRevision.run();
                pendingNotification = true;
            }
        }

        public final void publish() {
            threadCheck.run();
            if (!resolved) {
                throw new IllegalStateException("Unresolved storage transaction");
            }
            if (pendingNotification) {
                pendingNotification = false;
                publishChange.run();
            }
        }

        @Override
        public final void close() {
            if (!resolved) {
                resolve(false);
            }
        }
    }

    public static final class ChemicalStartLease extends StartLease {

        private final TransactionalChemicalTank.Lease storage;

        private ChemicalStartLease(TransactionalChemicalTank.Lease storage, Runnable threadCheck, Runnable incrementRevision, Runnable publishChange) {
            super(threadCheck, incrementRevision, publishChange);
            this.storage = storage;
        }

        public boolean drainExact(ChemicalStackData required) {
            requireOpen();
            return changed(storage.drainExact(required));
        }

        public boolean fillExact(ChemicalStackData required) {
            requireOpen();
            return changed(storage.fillExact(required));
        }

        @Override
        void resolveStorage(boolean commit) {
            storage.resolve(commit);
        }
    }

    public static final class EnergyStartLease extends StartLease {

        private final LongEnergyBuffer.Lease storage;

        private EnergyStartLease(LongEnergyBuffer.Lease storage, Runnable threadCheck, Runnable incrementRevision, Runnable publishChange) {
            super(threadCheck, incrementRevision, publishChange);
            this.storage = storage;
        }

        public boolean extractExact(long amount) {
            requireOpen();
            return changed(storage.extractExact(amount));
        }

        public boolean insertExact(long amount) {
            requireOpen();
            return changed(storage.insertExact(amount));
        }

        public boolean receiveExternalExact(EnergyAmount amount) {
            requireOpen();
            return changed(storage.receiveExternalExact(amount));
        }

        public boolean extractExternalExact(EnergyAmount amount) {
            requireOpen();
            return changed(storage.extractExternalExact(amount));
        }

        @Override
        void resolveStorage(boolean commit) {
            storage.resolve(commit);
        }
    }

    public static final class FluidStartLease extends StartLease {

        private final TransactionalFluidTank.Lease storage;

        private FluidStartLease(TransactionalFluidTank.Lease storage, Runnable threadCheck, Runnable incrementRevision, Runnable publishChange) {
            super(threadCheck, incrementRevision, publishChange);
            this.storage = storage;
        }

        /** Internal callback-free commit after an external network transfer. */
        public void replacePrepared(FluidStack prepared) {
            requireOpen();
            storage.replacePrepared(prepared);
            changed(true);
        }

        public boolean drainExact(FluidStack required) {
            requireOpen();
            return changed(storage.drainExact(required));
        }

        public boolean fillExact(FluidStack required) {
            requireOpen();
            return changed(storage.fillExact(required));
        }

        @Override
        void resolveStorage(boolean commit) {
            storage.resolve(commit);
        }
    }

    public static final class ItemStartLease extends StartLease {

        private final TransactionalItemStackHandler.Lease storage;

        private ItemStartLease(TransactionalItemStackHandler.Lease storage, Runnable threadCheck, Runnable incrementRevision, Runnable publishChange) {
            super(threadCheck, incrementRevision, publishChange);
            this.storage = storage;
        }

        public void replacePrepared(NonNullList<ItemStack> contents) {
            requireOpen();
            storage.replacePrepared(contents);
            changed(true);
        }

        public void replaceSlot(int slot, ItemStack stack) {
            requireOpen();
            storage.replaceSlot(slot, stack);
            changed(true);
        }

        @Override
        void resolveStorage(boolean commit) {
            storage.resolve(commit);
        }
    }
}
