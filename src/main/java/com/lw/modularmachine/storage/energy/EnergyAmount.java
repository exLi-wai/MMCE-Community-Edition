package com.lw.modularmachine.storage.energy;

import java.math.BigInteger;
import java.util.Objects;

/**
 * Internal exact, nonnegative FE amount, including protocol conversion
 * fractions.
 */
public record EnergyAmount(BigInteger numerator, BigInteger denominator) implements Comparable<EnergyAmount> {

    public static final EnergyAmount ZERO = new EnergyAmount(BigInteger.ZERO, BigInteger.ONE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    public EnergyAmount {
        Objects.requireNonNull(numerator);
        Objects.requireNonNull(denominator);
        if (numerator.signum() < 0 || denominator.signum() <= 0) {
            throw new IllegalArgumentException("Energy must be nonnegative with a positive denominator");
        }
        BigInteger divisor = numerator.gcd(denominator);
        numerator = numerator.divide(divisor);
        denominator = denominator.divide(divisor);
    }

    public static EnergyAmount of(long amount) {
        return amount == 0 ? ZERO : new EnergyAmount(BigInteger.valueOf(amount), BigInteger.ONE);
    }

    public EnergyAmount add(EnergyAmount other) {
        return new EnergyAmount(
                numerator.multiply(other.denominator).add(other.numerator.multiply(denominator)),
                denominator.multiply(other.denominator));
    }

    public EnergyAmount subtract(EnergyAmount other) {
        return new EnergyAmount(
                numerator.multiply(other.denominator).subtract(other.numerator.multiply(denominator)),
                denominator.multiply(other.denominator));
    }

    public EnergyAmount min(EnergyAmount other) {
        return compareTo(other) <= 0 ? this : other;
    }

    @Override
    public int compareTo(EnergyAmount other) {
        return numerator.multiply(other.denominator).compareTo(other.numerator.multiply(denominator));
    }

    public boolean isZero() {
        return numerator.signum() == 0;
    }

    public long floorLong() {
        return numerator.divide(denominator).min(LONG_MAX).longValueExact();
    }

    public EnergyAmount fraction() {
        return new EnergyAmount(numerator.remainder(denominator), denominator);
    }

    public long toUnitsFloor(EnergyAmount unit) {
        if (unit.isZero()) {
            throw new IllegalArgumentException("Energy unit must be positive");
        }
        return numerator.multiply(unit.denominator)
                .divide(denominator.multiply(unit.numerator))
                .min(LONG_MAX)
                .longValueExact();
    }

    public EnergyAmount times(long multiplier) {
        if (multiplier < 0) {
            throw new IllegalArgumentException("Energy multiplier must be nonnegative");
        }
        return new EnergyAmount(numerator.multiply(BigInteger.valueOf(multiplier)), denominator);
    }
}
