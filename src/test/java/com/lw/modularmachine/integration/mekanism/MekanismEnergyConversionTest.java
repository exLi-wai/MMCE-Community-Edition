package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.storage.energy.EnergyAmount;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.*;

class MekanismEnergyConversionTest {

    @Test
    void defaultConversionKeepsArbitraryActualJouleAmountsExactly() {
        EnergyAmount joule = MekanismEnergyIntegration.jouleAtRate(2.5);
        assertEquals(amount(2, 5), joule);
        assertEquals(EnergyAmount.of(2), joule.times(5));
        assertEquals(2, EnergyAmount.of(1).toUnitsFloor(joule));
        assertEquals(amount(1, 5), EnergyAmount.of(1).subtract(joule.times(2)));
    }

    @Test
    void longMaximumNeverPassesThroughDoubleOrInt() {
        EnergyAmount joule = MekanismEnergyIntegration.jouleAtRate(2.5);
        assertEquals(7_500_000_000_000_000_000L, EnergyAmount.of(3_000_000_000_000_000_000L).toUnitsFloor(joule));
        assertEquals(Long.MAX_VALUE, EnergyAmount.of(Long.MAX_VALUE).toUnitsFloor(joule));
        EnergyAmount actual = joule.times(Long.MAX_VALUE);
        assertEquals(3_689_348_814_741_910_322L, actual.floorLong());
        assertEquals(amount(4, 5), actual.fraction());
        assertEquals(EnergyAmount.of(Long.MAX_VALUE), actual.add(EnergyAmount.of(Long.MAX_VALUE).subtract(actual)));
    }

    @Test
    void smallRatesUseWholeJouleQuantumWithoutOverdrawingFe() {
        EnergyAmount joule = MekanismEnergyIntegration.jouleAtRate(0.0001);
        assertEquals(EnergyAmount.of(10_000), joule);
        assertEquals(0, EnergyAmount.of(9_999).toUnitsFloor(joule));
        long requested = EnergyAmount.of(Long.MAX_VALUE).toUnitsFloor(joule);
        assertEquals(922_337_203_685_477L, requested);
        assertEquals(EnergyAmount.of(5_807), EnergyAmount.of(Long.MAX_VALUE).subtract(joule.times(requested)));
        assertEquals(amount(10, 3), MekanismEnergyIntegration.jouleAtRate(0.3));
        assertEquals(amount(1, 10_000), MekanismEnergyIntegration.jouleAtRate(10_000));
    }

    @Test
    void changingRatePreservesPreviouslyStoredFeFraction() {
        EnergyAmount oldJoule = MekanismEnergyIntegration.jouleAtRate(2.5);
        var output = new LongEnergyBuffer(10, 10, false, () -> 0, () -> {});
        output.loadFraction(oldJoule);
        EnergyAmount newJoule = MekanismEnergyIntegration.jouleAtRate(3);
        assertEquals(oldJoule, output.exactStored());
        long requested = output.extractableAmount().toUnitsFloor(newJoule);
        assertEquals(1, requested);
        EnergyAmount actual = output.extractEnergyAmount(newJoule.times(requested), false);
        assertEquals(amount(1, 15), output.fraction());
        assertEquals(oldJoule, actual.add(output.exactStored()));
    }

    @Test
    void invalidRatesAreRejectedBeforeCreatingAConversion() {
        assertThrows(IllegalArgumentException.class, () -> MekanismEnergyIntegration.jouleAtRate(0));
        assertThrows(IllegalArgumentException.class, () -> MekanismEnergyIntegration.jouleAtRate(-1));
        assertThrows(IllegalArgumentException.class, () -> MekanismEnergyIntegration.jouleAtRate(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> MekanismEnergyIntegration.jouleAtRate(Double.POSITIVE_INFINITY));
    }

    private static EnergyAmount amount(long numerator, long denominator) {
        return new EnergyAmount(BigInteger.valueOf(numerator), BigInteger.valueOf(denominator));
    }
}
