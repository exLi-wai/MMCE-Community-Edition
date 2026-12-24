package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.util.math.DecimalProduct;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;

/** One (base + sum) * product, shared by every matching row in a recipe. */
final class ModifierExpression {

    static final ModifierExpression IDENTITY = new ModifierExpression(BigDecimal.ZERO, 0, Map.of(), false);
    private static final ModifierExpression ZERO = new ModifierExpression(BigDecimal.ZERO, 0, Map.of(), true);
    private final BigDecimal add;
    private final long exponent;
    private final Map<Long, Long> powers;
    private final boolean zero;
    private final DecimalProduct initial;

    private ModifierExpression(BigDecimal add, long exponent, Map<Long, Long> powers, boolean zero) {
        this.add = add;
        this.exponent = exponent;
        this.powers = powers;
        this.zero = zero;
        initial = product(DecimalProduct.INITIAL_PRECISION);
    }

    static final class Builder {

        private final Map<Long, Long> powers = new TreeMap<>();
        private BigDecimal add = BigDecimal.ZERO;
        private long twos;
        private long fives;
        private boolean zero;

        void include(RecipeModifier rule, int count) {
            if (zero) {
                return;
            }
            var value = BigDecimal.valueOf(rule.value()).stripTrailingZeros();
            if (rule.operation() == RecipeModifier.Operation.ADD) {
                add = add.add(value.multiply(BigDecimal.valueOf(count)));
            } else if (value.signum() == 0) {
                zero = true;
            } else {
                factor(value, count);
            }
        }

        // A finite decimal has only 2 and 5 in its denominator. Cancel both
        // across all blocks before taking powers, even for different bases.
        private void factor(BigDecimal value, int count) {
            long base = value.unscaledValue().longValueExact();
            int two = Long.numberOfTrailingZeros(base);
            base >>>= two;
            int five = 0;
            while (base % 5 == 0) {
                base /= 5;
                five++;
            }
            twos += (two - (long) value.scale()) * count;
            fives += (five - (long) value.scale()) * count;
            if (base != 1) {
                powers.merge(base, (long) count, Math::addExact);
            }
        }

        ModifierExpression build() {
            if (zero) {
                return ZERO;
            }
            // Pair the remaining twos and fives as a signed power of ten.
            if (twos != fives) {
                powers.put(twos > fives ? 2L : 5L, Math.abs(twos - fives));
            }
            return new ModifierExpression(add, Math.min(twos, fives), new TreeMap<>(powers), false);
        }
    }

    BigDecimal sum(BigDecimal base) {
        // A zero multiplier also cancels a negative intermediate sum.
        return zero ? BigDecimal.ZERO : base.add(add);
    }

    private DecimalProduct product(int precision) {
        var result = new DecimalProduct(BigDecimal.ONE, BigDecimal.ONE, exponent);
        for (var entry : powers.entrySet()) {
            result = result.timesPower(entry.getKey(), entry.getValue(), precision);
        }
        return result;
    }

    long amount(BigDecimal sum, int numerator, int denominator) {
        var divisor = BigDecimal.valueOf(denominator);
        var scaled = sum.multiply(BigDecimal.valueOf(numerator));
        return multiply(scaled, (value, shift) -> {
            long order = shift + value.precision() - value.scale() - 1;
            if (order < -1) {
                return BigDecimal.ZERO;
            }
            // At 1E29 even division by Integer.MAX_VALUE overflows a long.
            if (order > 28) {
                throw new ArithmeticException("Modifier amount overflows long");
            }
            return value.scaleByPowerOfTen(Math.toIntExact(shift)).divide(divisor, 0, RoundingMode.HALF_UP);
        }).longValueExact();
    }

    double chance(BigDecimal base) {
        var sum = sum(base);
        if (sum.signum() <= 0) {
            return 0;
        }
        return multiply(sum, (value, shift) -> {
            long order = shift + value.precision() - value.scale() - 1;
            if (order >= 0) {
                return 1.0;
            }
            // Values below 1E-324 round to zero even as a subnormal double.
            if (order < -324) {
                return 0.0;
            }
            return value.scaleByPowerOfTen(Math.toIntExact(shift)).doubleValue();
        });
    }

    /**
     * Refine only when discarded digits might change the final amount or
     * probability.
     */
    private <T> T multiply(BigDecimal value, BiFunction<BigDecimal, Long, T> finish) {
        if (value.signum() == 0) {
            return finish.apply(BigDecimal.ZERO, 0L);
        }
        var bounds = initial;
        int precision = DecimalProduct.INITIAL_PRECISION;
        while (true) {
            var low = finish.apply(value.multiply(bounds.lower()), bounds.exponent());
            if (bounds.exact() || low.equals(finish.apply(value.multiply(bounds.upper()), bounds.exponent()))) {
                return low;
            }
            precision = DecimalProduct.refine(precision);
            bounds = product(precision);
        }
    }
}
