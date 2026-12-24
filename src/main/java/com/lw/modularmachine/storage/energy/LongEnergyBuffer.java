package com.lw.modularmachine.storage.energy;

import net.neoforged.neoforge.energy.IEnergyStorage;

import java.util.function.LongSupplier;

/**
 * Owned by the server thread; all protocols share the same exact FE balance and
 * tick limits. The fractional part preserves native protocol conversion
 * residue.
 */
public final class LongEnergyBuffer implements IEnergyStorage {

    private final long capacity;
    private final long transferLimit;
    private final boolean input;
    private final boolean output;
    private final LongSupplier clock;
    private final Runnable changed;
    private final Runnable beforeMutation;
    private long stored;
    private EnergyAmount fraction = EnergyAmount.ZERO;
    private long budgetTick = Long.MIN_VALUE;
    private EnergyAmount received = EnergyAmount.ZERO;
    private EnergyAmount extracted = EnergyAmount.ZERO;
    private Lease active;

    public LongEnergyBuffer(long capacity, long transferLimit, boolean input, LongSupplier clock, Runnable changed) {
        this(capacity, transferLimit, input, clock, () -> {}, changed);
    }

    public LongEnergyBuffer(long capacity, long transferLimit, boolean input, LongSupplier clock, Runnable beforeMutation, Runnable changed) {
        this(capacity, transferLimit, input, !input, clock, beforeMutation, changed);
    }

    public LongEnergyBuffer(long capacity, long transferLimit, boolean input, boolean output, LongSupplier clock, Runnable beforeMutation, Runnable changed) {
        if (capacity <= 0 || transferLimit <= 0) {
            throw new IllegalArgumentException("Invalid energy capacity/rate");
        }
        this.capacity = capacity;
        this.transferLimit = transferLimit;
        this.input = input;
        this.output = output;
        this.clock = clock;
        this.changed = changed;
        this.beforeMutation = beforeMutation;
    }

    private EnergyAmount receiveAllowance() {
        return EnergyAmount.of(transferLimit).subtract(clock.getAsLong() == budgetTick ? received : EnergyAmount.ZERO);
    }

    private EnergyAmount extractAllowance() {
        return EnergyAmount.of(transferLimit).subtract(clock.getAsLong() == budgetTick ? extracted : EnergyAmount.ZERO);
    }

    private void rollTick() {
        long now = clock.getAsLong();
        if (now != budgetTick) {
            budgetTick = now;
            received = EnergyAmount.ZERO;
            extracted = EnergyAmount.ZERO;
        }
    }

    @Override
    public int receiveEnergy(int amount, boolean simulate) {
        return (int) receiveEnergyLong(amount, simulate);
    }

    public long receiveEnergyLong(long amount, boolean simulate) {
        readAllowed();
        if (!input || amount <= 0) {
            return 0;
        }
        long accepted = Math.min(amount, receivableNow());
        if (!simulate && accepted > 0) {
            beforeMutation.run();
            rollTick();
            stored += accepted;
            received = received.add(EnergyAmount.of(accepted));
            changed.run();
        }
        return accepted;
    }

    public EnergyAmount receiveEnergyAmount(EnergyAmount amount, boolean simulate) {
        readAllowed();
        if (!input || amount.isZero()) {
            return EnergyAmount.ZERO;
        }
        EnergyAmount accepted = amount.min(receivableAmount());
        if (!simulate && !accepted.isZero()) {
            beforeMutation.run();
            rollTick();
            setExactStored(storedAmount().add(accepted));
            received = received.add(accepted);
            changed.run();
        }
        return accepted;
    }

    @Override
    public int extractEnergy(int amount, boolean simulate) {
        return (int) extractEnergyLong(amount, simulate);
    }

    public long extractEnergyLong(long amount, boolean simulate) {
        readAllowed();
        if (!output || amount <= 0) {
            return 0;
        }
        long accepted = Math.min(amount, extractableNow());
        if (!simulate && accepted > 0) {
            beforeMutation.run();
            rollTick();
            stored -= accepted;
            extracted = extracted.add(EnergyAmount.of(accepted));
            changed.run();
        }
        return accepted;
    }

    public EnergyAmount extractEnergyAmount(EnergyAmount amount, boolean simulate) {
        readAllowed();
        if (!output || amount.isZero()) {
            return EnergyAmount.ZERO;
        }
        EnergyAmount accepted = amount.min(extractableAmount());
        if (!simulate && !accepted.isZero()) {
            beforeMutation.run();
            rollTick();
            setExactStored(storedAmount().subtract(accepted));
            extracted = extracted.add(accepted);
            changed.run();
        }
        return accepted;
    }

    public boolean transferExactTo(LongEnergyBuffer target, long amount) {
        readAllowed();
        target.readAllowed();
        if (!input || !target.output || target == this || amount <= 0) {
            return false;
        }
        beforeMutation.run();
        target.beforeMutation.run();
        if (!canTransferExactTo(target, amount)) {
            return false;
        }
        rollTick();
        target.rollTick();
        stored -= amount;
        extracted = extracted.add(EnergyAmount.of(amount));
        target.stored += amount;
        target.received = target.received.add(EnergyAmount.of(amount));
        changed.run();
        target.changed.run();
        return true;
    }

    public boolean canTransferExactTo(LongEnergyBuffer target, long amount) {
        readAllowed();
        target.readAllowed();
        return input && target.output && target != this && amount > 0 && stored >= amount && extractAllowance().compareTo(EnergyAmount.of(amount)) >= 0 && target.receivableAmount().compareTo(EnergyAmount.of(amount)) >= 0;
    }

    /**
     * Only used during deserialization, before this buffer is exposed to
     * capabilities.
     */
    public void load(long amount) {
        loadPreservingExcess(Math.min(amount, capacity));
    }

    public void loadPreservingExcess(long amount) {
        readAllowed();
        beforeMutation.run();
        stored = Math.max(0, amount);
        fraction = EnergyAmount.ZERO;
    }

    /**
     * Internal deserialization of the fraction belonging to the same FE balance.
     */
    public void loadFraction(EnergyAmount amount) {
        readAllowed();
        if (amount.compareTo(EnergyAmount.of(1)) >= 0) {
            throw new IllegalArgumentException("Stored energy fraction must be less than one FE");
        }
        beforeMutation.run();
        fraction = amount;
    }

    public EnergyAmount fraction() {
        readAllowed();
        return fraction;
    }

    public EnergyAmount exactStored() {
        readAllowed();
        return storedAmount();
    }

    private EnergyAmount storedAmount() {
        return EnergyAmount.of(stored).add(fraction);
    }

    private void setExactStored(EnergyAmount amount) {
        stored = amount.floorLong();
        fraction = amount.fraction();
    }

    public long stored() {
        readAllowed();
        return stored;
    }

    public long extractableNow() {
        readAllowed();

        return extractableAmount().floorLong();
    }

    public long receivableNow() {
        readAllowed();
        return receivableAmount().floorLong();
    }

    public EnergyAmount extractableAmount() {
        readAllowed();
        return storedAmount().min(extractAllowance());
    }

    public EnergyAmount receivableAmount() {
        readAllowed();
        return freeCapacity().min(receiveAllowance());
    }

    private EnergyAmount freeCapacity() {
        EnergyAmount maximum = EnergyAmount.of(capacity);
        EnergyAmount balance = storedAmount();
        return balance.compareTo(maximum) >= 0 ? EnergyAmount.ZERO : maximum.subtract(balance);
    }

    private void readAllowed() {
        if (active != null) {
            throw new IllegalStateException("Energy buffer is in an atomic recipe transaction");
        }
    }

    public boolean isInTransaction() {
        return active != null;
    }

    public long committedAmount() {
        return active == null ? stored : active.beforeStored;
    }

    public Lease acquire() {
        readAllowed();
        beforeMutation.run();
        active = new Lease(stored, fraction, budgetTick, received, extracted);

        return active;
    }

    public final class Lease implements AutoCloseable {

        private final long beforeStored, beforeBudgetTick;
        private final EnergyAmount beforeFraction, beforeReceived, beforeExtracted;
        private boolean resolved;

        private Lease(long beforeStored, EnergyAmount beforeFraction, long beforeBudgetTick, EnergyAmount beforeReceived, EnergyAmount beforeExtracted) {
            this.beforeStored = beforeStored;
            this.beforeFraction = beforeFraction;
            this.beforeBudgetTick = beforeBudgetTick;
            this.beforeReceived = beforeReceived;
            this.beforeExtracted = beforeExtracted;
        }

        public boolean extractExact(long amount) {
            check();
            return amount > 0 && extractExact(EnergyAmount.of(amount), true);
        }

        public boolean extractExternalExact(long amount) {
            check();
            return amount > 0 && extractExternalExact(EnergyAmount.of(amount));
        }

        public boolean extractExternalExact(EnergyAmount amount) {
            return extractExact(amount, false);
        }

        private boolean extractExact(EnergyAmount amount, boolean inputSide) {
            check();
            EnergyAmount available = storedAmount().min(extractAllowance());
            if (!(inputSide ? input : output) || amount.isZero() || amount.compareTo(available) > 0) {
                return false;
            }
            rollTick();
            setExactStored(storedAmount().subtract(amount));
            extracted = extracted.add(amount);

            return true;
        }

        /**
         * Machine production fills an output hatch with its long per-tick allowance.
         */
        public boolean insertExact(long amount) {
            check();
            return amount > 0 && insertExact(EnergyAmount.of(amount), false);
        }

        public boolean receiveExternalExact(long amount) {
            check();
            return amount > 0 && receiveExternalExact(EnergyAmount.of(amount));
        }

        public boolean receiveExternalExact(EnergyAmount amount) {
            return insertExact(amount, true);
        }

        private boolean insertExact(EnergyAmount amount, boolean inputSide) {
            check();
            EnergyAmount available = freeCapacity().min(receiveAllowance());
            if (!(inputSide ? input : output) || amount.isZero() || amount.compareTo(available) > 0) {
                return false;
            }
            rollTick();
            setExactStored(storedAmount().add(amount));
            received = received.add(amount);
            return true;
        }

        public void resolve(boolean commit) {
            check();
            if (!commit) {
                stored = beforeStored;
                fraction = beforeFraction;
                budgetTick = beforeBudgetTick;
                received = beforeReceived;
                extracted = beforeExtracted;
            }
            active = null;
            resolved = true;
        }

        private void check() {
            if (resolved || active != this) {
                throw new IllegalStateException("Stale energy lease");
            }
        }

        @Override
        public void close() {
            if (!resolved) {
                resolve(false);
            }
        }
    }

    public long capacity() {
        return capacity;
    }

    public long transferLimit() {
        return transferLimit;
    }

    @Override
    public int getEnergyStored() {
        readAllowed();

        return (int) Math.min(stored, Integer.MAX_VALUE);
    }

    @Override
    public int getMaxEnergyStored() {
        return (int) Math.min(capacity, Integer.MAX_VALUE);
    }

    @Override
    public boolean canExtract() {
        readAllowed();

        return output;
    }

    @Override
    public boolean canReceive() {
        readAllowed();

        return input;
    }
}
