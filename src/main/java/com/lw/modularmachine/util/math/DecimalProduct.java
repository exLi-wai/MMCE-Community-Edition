package com.lw.modularmachine.util.math;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Internal bounds on a positive product. Both endpoints share a decimal
 * exponent so even very large powers stay within BigDecimal's int scale. Refine
 * with more digits only when the endpoints give different results.
 */
public record DecimalProduct(BigDecimal lower, BigDecimal upper, long exponent) {

    public static final int INITIAL_PRECISION = 48;
    public static final DecimalProduct UNIT = new DecimalProduct(BigDecimal.ONE, BigDecimal.ONE, 0);

    public DecimalProduct {
        int shift = lower.precision() - lower.scale() - 1;
        lower = lower.scaleByPowerOfTen(-shift);
        upper = upper.scaleByPowerOfTen(-shift);
        exponent = Math.addExact(exponent, shift);
    }

    /**
     * Stop with a diagnostic if the bounds still disagree after eight refinements.
     */
    public static int refine(int precision) {
        if (precision >= (INITIAL_PRECISION << 8)) {
            throw new ArithmeticException("Decimal product could not be resolved within the precision budget");
        }

        return Math.multiplyExact(precision, 2);
    }

    public boolean exact() {
        return lower.equals(upper);
    }

    private DecimalProduct times(DecimalProduct other, int precision) {
        var low = lower.multiply(other.lower);
        var high = exact() && other.exact() ? low : upper.multiply(other.upper);
        if (low.precision() > precision) {
            low = low.round(new MathContext(precision, RoundingMode.DOWN));
        }
        if (high.precision() > precision) {
            high = high.round(new MathContext(precision, RoundingMode.UP));
        }

        return new DecimalProduct(low, high, Math.addExact(exponent, other.exponent));
    }

    public DecimalProduct timesPower(long base, long power, int precision) {
        var result = this;
        var value = BigDecimal.valueOf(base);
        var factor = new DecimalProduct(value, value, 0);
        while (power > 0) {
            if ((power & 1) != 0) {
                result = result.times(factor, precision);
            }
            power >>>= 1;
            if (power > 0) {
                factor = factor.times(factor, precision);
            }
        }

        return result;
    }
}
