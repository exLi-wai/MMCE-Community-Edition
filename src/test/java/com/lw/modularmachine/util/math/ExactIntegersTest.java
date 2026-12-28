package com.lw.modularmachine.util.math;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExactIntegersTest {

    @Test
    void floatConversionUsesTheStoredValueAcrossTheLongRange() {
        assertEquals(123456792L, ExactIntegers.longValueExact(123456792f));
        assertEquals(1L << 48, ExactIntegers.longValueExact(0x1p48f));
        assertEquals(Long.MIN_VALUE, ExactIntegers.longValueExact(-0x1p63f));
        assertThrows(ArithmeticException.class, () -> ExactIntegers.longValueExact(0x1p63f));
        assertThrows(ArithmeticException.class, () -> ExactIntegers.longValueExact(Math.nextDown(-0x1p63f)));
        assertThrows(ArithmeticException.class, () -> ExactIntegers.longValueExact(0.5f));
        assertThrows(NumberFormatException.class, () -> ExactIntegers.longValueExact(Float.NaN));
    }
}
