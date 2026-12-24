package com.lw.modularmachine.storage.energy;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class LongEnergyBufferTest {

    @Test
    void loweredCapacityKeepsSavedStockAndBlocksNewInput() {
        var input = new LongEnergyBuffer(10, 10, true, () -> 0, () -> {});
        input.loadPreservingExcess(15);
        assertEquals(15, input.stored());
        assertEquals(0, input.receivableNow());
        assertEquals(0, input.receiveEnergyLong(1, false));
        try (var lease = input.acquire()) {
            assertTrue(lease.extractExact(8));
        }
        assertEquals(15, input.stored());
        try (var lease = input.acquire()) {
            assertTrue(lease.extractExact(8));
            lease.resolve(true);
        }
        assertEquals(3, input.receiveEnergyLong(4, false));
        assertEquals(10, input.stored());
    }

    @Test
    void longOutputDoesNotNarrowToTheFeAdapterLimit() {
        long amount = 3_000_000_000L;
        var output = new LongEnergyBuffer(amount, amount, false, () -> 0, () -> {});
        output.load(amount);
        assertEquals(amount, output.extractEnergyLong(amount, false));
        assertEquals(0, output.stored());
    }

    @Test
    void longInputDoesNotNarrowBeforeApplyingCapacity() {
        var input = new LongEnergyBuffer(Long.MAX_VALUE, Long.MAX_VALUE, true, () -> 0, () -> {});
        assertEquals(Long.MAX_VALUE, input.receiveEnergyLong(Long.MAX_VALUE, true));
        assertEquals(0, input.stored());
        assertEquals(Long.MAX_VALUE, input.receiveEnergyLong(Long.MAX_VALUE, false));
        assertEquals(0, input.receiveEnergyLong(1, false));
        assertEquals(Long.MAX_VALUE, input.stored());
    }

    @Test
    void rejectedWriteRunsGuardBeforeChangingStorage() {
        var input = new LongEnergyBuffer(2048, 128, true, () -> 0, () -> {
            throw new IllegalStateException("wrong thread");
        }, () -> {});
        assertEquals(128, input.receiveEnergy(128, true));
        assertThrows(IllegalStateException.class, () -> input.receiveEnergy(128, false));
        assertEquals(0, input.stored());
    }

    @Test
    void simulationIsLosslessAndDoesNotSpendTickBudget() {
        AtomicLong tick = new AtomicLong();
        AtomicInteger changed = new AtomicInteger();
        var input = new LongEnergyBuffer(2048, 128, true, tick::get, changed::incrementAndGet);
        assertEquals(128, input.receiveEnergy(256, true));
        assertEquals(128, input.receiveEnergy(256, true));
        assertEquals(0, input.stored());
        assertEquals(0, changed.get());
        assertEquals(128, input.receiveEnergy(256, false));
        assertEquals(0, input.receiveEnergy(128, false));
        tick.incrementAndGet();
        assertEquals(128, input.receiveEnergy(128, false));
        assertEquals(256, input.stored());
    }

    @Test
    void longCapacityDoesNotNarrowToNegativeFeValues() {
        var energy = new LongEnergyBuffer(Long.MAX_VALUE, Long.MAX_VALUE, false, () -> 0, () -> {});
        energy.load(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, energy.stored());
        assertEquals(Integer.MAX_VALUE, energy.getEnergyStored());
        assertEquals(Integer.MAX_VALUE, energy.getMaxEnergyStored());
        assertEquals(Integer.MAX_VALUE, energy.extractEnergy(Integer.MAX_VALUE, true));
        assertEquals(Long.MAX_VALUE, energy.stored());
    }

    @Test
    void blockedOutputChangesNeitherBuffer() {
        var input = new LongEnergyBuffer(2048, 128, true, () -> 0, () -> {});
        var output = new LongEnergyBuffer(64, 128, false, () -> 0, () -> {});
        input.load(128);
        assertFalse(input.transferExactTo(output, 128));
        assertEquals(128, input.stored());
        assertEquals(0, output.stored());
    }

    @Test
    void exactTransferConservesEnergyAndLimitsCumulativeIo() {
        AtomicLong tick = new AtomicLong();
        var input = new LongEnergyBuffer(2048, 128, true, tick::get, () -> {});
        var output = new LongEnergyBuffer(2048, 128, false, tick::get, () -> {});
        input.load(512);
        assertTrue(input.transferExactTo(output, 128));
        assertFalse(input.transferExactTo(output, 1));
        assertEquals(512, input.stored() + output.stored());
        assertEquals(128, output.extractEnergy(256, false));
        assertEquals(0, output.extractEnergy(1, false));
        tick.incrementAndGet();
        assertTrue(input.transferExactTo(output, 128));
        assertEquals(256, input.stored());
        assertEquals(128, output.stored());
    }

    @Test
    void externalDirectionAndInvalidAmountsAreRejected() {
        var input = new LongEnergyBuffer(2048, 128, true, () -> 0, () -> {});
        var output = new LongEnergyBuffer(2048, 128, false, () -> 0, () -> {});
        input.load(128);
        output.load(128);
        assertEquals(0, input.extractEnergy(10, false));
        assertEquals(0, output.receiveEnergy(10, false));
        assertEquals(0, input.receiveEnergy(-1, false));
        assertFalse(input.transferExactTo(input, 1));
        assertFalse(output.transferExactTo(input, 1));
    }

    @Test
    void energyLeaseRollsBackAndChargesTheCurrentTickExtractionBudget() {
        AtomicLong tick = new AtomicLong();
        var input = new LongEnergyBuffer(1024, 8, true, tick::get, () -> {});
        input.load(10);
        var rollback = input.acquire();
        assertTrue(rollback.extractExact(8));
        assertFalse(rollback.extractExact(1));
        assertThrows(IllegalStateException.class, input::stored);
        rollback.resolve(false);
        assertEquals(10, input.stored());
        var commit = input.acquire();
        assertTrue(commit.extractExact(8));
        commit.resolve(true);
        assertEquals(2, input.stored());
        assertEquals(0, input.extractableNow());
        tick.incrementAndGet();
        assertEquals(2, input.extractableNow());
    }

    @Test
    void rollbackRestoresReceiveAndExtractAllowancesAcrossTickRollover() {
        AtomicLong tick = new AtomicLong();
        var input = new LongEnergyBuffer(64, 10, true, tick::get, () -> {});
        input.load(20);
        assertEquals(4, input.receiveEnergyLong(4, false));

        var earlierCommit = input.acquire();
        assertTrue(earlierCommit.extractExact(3));
        earlierCommit.resolve(true);
        assertEquals(7, input.extractableNow());
        assertEquals(6, input.receivableNow());

        var rollback = input.acquire();
        assertTrue(rollback.extractExact(7));
        tick.incrementAndGet();
        assertTrue(rollback.extractExact(5));
        rollback.resolve(false);

        assertEquals(21, input.stored());
        tick.set(0);
        assertEquals(7, input.extractableNow(), "The earlier committed extraction allowance was lost");
        assertEquals(6, input.receivableNow(), "The earlier receive allowance was lost");
        tick.incrementAndGet();
        assertEquals(10, input.extractableNow(), "Rollback kept the failed lease's new-tick extraction");
        assertEquals(10, input.receivableNow(), "Rollback kept the failed lease's new-tick receipt state");
    }

    @Test
    void outputLeaseRollbackRestoresCommittedIoBudgetsAcrossTickRollover() {
        AtomicLong tick = new AtomicLong();
        var output = new LongEnergyBuffer(64, 10, false, tick::get, () -> {});
        output.load(20);

        var earlierCommit = output.acquire();
        assertTrue(earlierCommit.insertExact(2));
        earlierCommit.resolve(true);
        assertEquals(22, output.stored());
        assertEquals(8, output.receivableNow());
        assertEquals(10, output.extractableNow());
        assertEquals(3, output.extractEnergyLong(3, false));

        var rollback = output.acquire();
        assertTrue(rollback.insertExact(4));
        tick.incrementAndGet();
        assertTrue(rollback.insertExact(8));
        rollback.resolve(false);

        assertEquals(19, output.stored());
        assertEquals(10, output.receivableNow(), "Failed output lease retained the rolled-over receive allowance");
        assertEquals(10, output.extractableNow(), "Failed output lease retained the rolled-over extract allowance");
        tick.set(0);
        assertEquals(8, output.receivableNow(), "Rollback lost an earlier committed receipt allowance");
        assertEquals(7, output.extractableNow(), "Rollback lost an earlier committed extraction allowance");
    }
}
