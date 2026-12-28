package com.lw.modularmachine.util.math;

import java.math.BigDecimal;

/** Pure exact integer conversion; callers retain range and error policy. */
public final class ExactIntegers {

    private ExactIntegers() {}

    /**
     * Script floating values outside this range require an exact representation.
     */
    public static boolean unsafeFloatingInteger(Number value) {
        return (value instanceof Double || value instanceof Float) && Math.abs(value.doubleValue()) > 9007199254740991D;
    }

    /**
     * Check the original script argument before a language bridge can truncate it.
     */
    public static int intValueExact(Object source, String field, int minimum) {
        final int value;
        try {
            if (source instanceof Integer integer) {
                value = integer;
            } else if (source instanceof Number number) {
                value = Math.toIntExact(longValueExact(number));
            } else if (source instanceof CharSequence text) {
                value = new BigDecimal(text.toString()).intValueExact();
            } else {
                throw new IllegalArgumentException(field + " requires a number or decimal text");
            }
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalArgumentException(field + " requires an exact int", invalid);
        }
        if (value < minimum) {
            throw new IllegalArgumentException(field + " must be at least " + minimum);
        }
        return value;
    }

    /** Preserves decimal parsing, exactness, overflow and null exceptions. */
    public static long longValueExact(Number value) {
        if (value instanceof Float floating) {
            // Float.toString() can round an integer (123456792f prints as 1.2345679E8).
            // Widening is lossless and BigDecimal(double) captures the exact binary value.
            return new BigDecimal(floating.doubleValue()).longValueExact();
        }
        return new BigDecimal(value.toString()).longValueExact();
    }
}
