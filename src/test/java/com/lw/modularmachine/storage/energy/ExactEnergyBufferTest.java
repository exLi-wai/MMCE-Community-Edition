package com.lw.modularmachine.storage.energy;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ExactEnergyBufferTest {

    private static final EnergyAmount ONE_JOULE = amount(2, 5);

    @Test
    void conversionPreservesLongPrecisionAndSaturatesOnlyTheProtocolRequest() {
        EnergyAmount maximum = EnergyAmount.of(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, maximum.toUnitsFloor(ONE_JOULE));
        EnergyAmount transferred = ONE_JOULE.times(Long.MAX_VALUE);
        assertEquals(maximum, transferred.add(maximum.subtract(transferred)));
        assertEquals(ONE_JOULE, new EnergyAmount(BigInteger.valueOf(4), BigInteger.TEN));
        assertEquals(0, amount(1, 10).toUnitsFloor(ONE_JOULE));
        assertThrows(IllegalArgumentException.class, () -> ONE_JOULE.subtract(EnergyAmount.of(1)));
    }

    @Test
    void nativeFractionAndIntegerFeShareCapacityAndTickAllowance() {
        AtomicLong tick = new AtomicLong();
        var input = new LongEnergyBuffer(2, 1, true, tick::get, () -> {});
        assertEquals(ONE_JOULE, input.receiveEnergyAmount(ONE_JOULE, true));
        assertEquals(EnergyAmount.ZERO, input.exactStored());
        assertEquals(ONE_JOULE, input.receiveEnergyAmount(ONE_JOULE, false));
        assertEquals(0, input.receiveEnergyLong(1, false));
        assertEquals(amount(3, 5), input.receivableAmount());
        assertEquals(amount(3, 5), input.receiveEnergyAmount(EnergyAmount.of(1), false));
        assertEquals(EnergyAmount.of(1), input.exactStored());
        tick.incrementAndGet();
        assertEquals(1, input.receiveEnergyLong(1, false));
        assertEquals(EnergyAmount.ZERO, input.receivableAmount());
    }

    @Test
    void arbitraryPartialSettlementSurvivesRecipeExtractionAndRollback() {
        var input = new LongEnergyBuffer(10, 10, true, () -> 0, () -> {});
        input.receiveEnergyAmount(amount(12, 5), false);
        try (var lease = input.acquire()) {
            assertTrue(lease.extractExact(2));
            assertTrue(lease.receiveExternalExact(amount(1, 5)));
            assertThrows(IllegalStateException.class, input::fraction);
        }
        assertEquals(amount(12, 5), input.exactStored());
        assertEquals(amount(38, 5), input.receivableAmount());
        try (var lease = input.acquire()) {
            assertTrue(lease.extractExact(2));
            lease.resolve(true);
        }
        assertEquals(ONE_JOULE, input.exactStored());
        assertEquals(0, input.stored());
    }

    @Test
    void outputFractionDebitsExactBalanceAndCumulativeBudget() {
        var output = new LongEnergyBuffer(10, 2, false, () -> 0, () -> {});
        output.load(4);
        try (var lease = output.acquire()) {
            assertTrue(lease.extractExternalExact(ONE_JOULE));
            lease.resolve(true);
        }
        assertEquals(amount(18, 5), output.exactStored());
        assertEquals(1, output.extractEnergyLong(2, false));
        assertEquals(amount(3, 5), output.extractableAmount());
        assertEquals(amount(3, 5), output.extractEnergyAmount(EnergyAmount.of(1), false));
        assertEquals(EnergyAmount.of(2), output.exactStored());
        assertEquals(EnergyAmount.ZERO, output.extractableAmount());
    }

    @Test
    void fractionIsPreservedOnCapacityReductionAndResetOnWholeBalanceLoad() {
        var input = new LongEnergyBuffer(2, 10, true, () -> 0, () -> {});
        input.loadPreservingExcess(3);
        input.loadFraction(ONE_JOULE);
        assertEquals(amount(17, 5), input.exactStored());
        assertEquals(EnergyAmount.ZERO, input.receivableAmount());
        assertThrows(IllegalArgumentException.class, () -> input.loadFraction(EnergyAmount.of(1)));
        input.load(1);
        assertEquals(EnergyAmount.ZERO, input.fraction());
    }

    @Test
    void transferUsesFractionalFreeSpaceWithoutDestroyingEitherFraction() {
        var input = new LongEnergyBuffer(4, 4, true, () -> 0, () -> {});
        var output = new LongEnergyBuffer(2, 4, false, () -> 0, () -> {});
        input.load(2);
        input.loadFraction(ONE_JOULE);
        output.loadFraction(ONE_JOULE);
        assertFalse(input.transferExactTo(output, 2));
        assertTrue(input.transferExactTo(output, 1));
        assertEquals(amount(7, 5), input.exactStored());
        assertEquals(amount(7, 5), output.exactStored());
    }

    private static EnergyAmount amount(long numerator, long denominator) {
        return new EnergyAmount(BigInteger.valueOf(numerator), BigInteger.valueOf(denominator));
    }
}
