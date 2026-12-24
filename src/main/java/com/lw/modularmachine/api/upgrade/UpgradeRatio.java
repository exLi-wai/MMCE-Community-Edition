package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.util.math.DecimalProduct;
import com.lw.modularmachine.util.math.ExactIntegers;

import dev.latvian.mods.rhino.util.HideFromJS;
import dev.latvian.mods.rhino.util.RemapForJS;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Exact source powers and the once-truncated value used by new runs. */
public final class UpgradeRatio {

    private static final BigDecimal MAX_FEE = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final BigDecimal MINIMUM = BigDecimal.valueOf(1, 2);
    private static final UpgradeRatio ONE = new UpgradeRatio(Map.of(), new Hundredths(1, 0), null);
    // Three int words per distinct base, at most 768 KiB per factor table
    // plus its count. Repeated slots and stack sizes only change exponents.
    public static final int MAX_FACTORS = 65_536;
    private final Map<Integer, Long> powers;
    private final Hundredths value;
    private final Display oversized;

    private record Hundredths(long whole, int cents) {

        boolean exceeds(int limit) {
            return whole > limit || whole == limit && cents != 0;
        }
    }

    /**
     * A nonzero exponent denotes only the leading digits of a ratio beyond the long
     * range.
     */
    public record Display(long whole, int cents, long exponent) {

        public Display {
            if (whole < 0 || cents < 0 || cents > 99 || whole == 0 && cents == 0 || exponent == 0 && whole == Long.MAX_VALUE && cents != 0 || exponent != 0 && (exponent < 18 || whole < 1 || whole > 9 || exponent == 18 && whole * 100 + cents < 922)) {
                throw new IllegalArgumentException("Invalid upgrade display");
            }
        }

        public boolean exceeds(int limit) {
            return exponent != 0 || whole > limit || whole == limit && cents != 0;
        }

        public String compact() {
            if (exponent != 0 || whole < 10) {
                return toString();
            }
            String digits = Long.toString(whole);
            String leading = digits + (cents < 10 ? "0" : "") + cents;

            return leading.charAt(0) + "." + leading.substring(1, 3) + "E" + (digits.length() - 1);
        }

        @Override
        public String toString() {
            String decimal = whole + "." + (cents < 10 ? "0" : "") + cents;
            return exponent == 0 ? decimal : decimal + "E" + exponent;
        }
    }

    public record Factor(int base, long power) {

        public Factor {
            if (base <= 1 || power == 0 || power == Long.MIN_VALUE) {
                throw new IllegalArgumentException("Invalid upgrade source factor");
            }
        }
    }

    @RemapForJS("of")
    public static UpgradeRatio fromNumbers(Object numerator, Object denominator) {
        return of(
                ExactIntegers.intValueExact(numerator, "numerator", 1),
                ExactIntegers.intValueExact(denominator, "denominator", 1));
    }

    @HideFromJS
    public static UpgradeRatio of(int numerator, int denominator) {
        if (numerator <= 0 || denominator <= 0) {
            throw new IllegalArgumentException("Upgrade ratios must be positive");
        }
        if (numerator == denominator) {
            return ONE;
        }
        int common = gcd(numerator, denominator);
        int top = numerator / common;
        int bottom = denominator / common;
        Map<Integer, Long> powers;
        if (top == 1) {
            powers = Map.of(bottom, -1L);
        } else if (bottom == 1) {
            powers = Map.of(top, 1L);
        } else {
            powers = Map.of(top, 1L, bottom, -1L);
        }

        long hundredths = Math.max(1, 100L * top / bottom);

        return new UpgradeRatio(powers, new Hundredths(hundredths / 100, (int) (hundredths % 100)), null);
    }

    private UpgradeRatio(Map<Integer, Long> powers, Hundredths value, Display oversized) {
        if ((value == null) == (oversized == null)) {
            throw new IllegalArgumentException("Expected exactly one upgrade value");
        }
        this.powers = powers;
        this.value = value;
        this.oversized = oversized;
    }

    public Display display() {
        return value == null ? oversized : new Display(value.whole, value.cents, 0);
    }

    boolean exceeds(int limit) {
        return value == null || value.exceeds(limit);
    }

    /** Internal. Older saves have a usable fee but no recoverable source. */
    @HideFromJS
    public static UpgradeRatio legacyFraction(int numerator, int denominator) {
        var ratio = of(numerator, denominator);
        if (!ratio.fitsFraction()) {
            throw new IllegalArgumentException("Invalid legacy fraction");
        }

        return new UpgradeRatio(null, ratio.value, null);
    }

    public boolean hasSource() {
        return powers != null;
    }

    private Map<Integer, Long> factors() {
        if (!hasSource()) {
            throw new IllegalArgumentException("Legacy upgrade fractions cannot be recomposed");
        }

        return powers;
    }

    public List<Factor> sourceFactors() {
        return factors().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> new Factor(e.getKey(), e.getValue())).toList();
    }

    /** Internal reconstruction from a bounded, strictly ordered source table. */
    @HideFromJS
    public static UpgradeRatio restore(List<Factor> factors) {
        if (factors.size() > MAX_FACTORS) {
            throw new IllegalArgumentException("Too many upgrade factors");
        }
        var product = new Product();
        int previous = 1;
        for (var factor : factors) {
            if (factor.base <= previous) {
                throw new IllegalArgumentException("Duplicate or unordered upgrade factor");
            }
            product.add(factor.base, factor.power);
            previous = factor.base;
        }

        return product.finish();
    }

    /**
     * Ordinary publications compare by fee. A leading label cannot identify an
     * exact product.
     */
    Object publicationKey() {
        return value == null ? powers : value;
    }

    public boolean fitsFraction() {
        if (value == null) {
            return false;
        }
        int common = gcd(value.cents, 100);

        return value.whole <= (Integer.MAX_VALUE - value.cents / common) / (100 / common);
    }

    private static int gcd(long left, int right) {
        while (right != 0) {
            int remainder = (int) (left % right);
            left = right;
            right = remainder;
        }

        return Math.toIntExact(left);
    }

    /**
     * Compatibility view only. Check fitsFraction before using either int accessor.
     */
    public int numerator() {
        int denominator = denominator();

        return (int) (value.whole * denominator + value.cents / (100 / denominator));
    }

    public int denominator() {
        if (!fitsFraction()) {
            throw new ArithmeticException("Upgrade ratio cannot fit in an integer fraction");
        }
        return 100 / gcd(value.cents, 100);
    }

    long multiplyCeil(long base) {
        if (base < 0) {
            throw new IllegalArgumentException("Negative upgrade base");
        }
        if (base == 0) {
            return 0;
        }
        if (value == null) {
            throw new ArithmeticException("Upgrade factor exceeds long range");
        }
        // Split the base, so neither the ratio nor the fee needs to fit as hundredths.
        long integral = Math.multiplyExact(base, value.whole);
        long partial = (base / 100) * value.cents;
        long tail = Math.ceilDiv((base % 100) * value.cents, 100L);

        return Math.addExact(integral, Math.addExact(partial, tail));
    }

    long divideCeil(int duration) {
        // A speed at least as large as the positive duration always finishes in one
        // tick.
        // Otherwise both scaled operands fit in a long, even at the largest int
        // duration.
        if (value == null || value.whole >= duration) {
            return 1;
        }
        return Math.ceilDiv(100L * duration, 100L * value.whole + value.cents);
    }

    UpgradeRatio power(int count) {
        if (count == 1 || this == ONE) {
            return this;
        }
        var product = new Product();
        factors().forEach((base, power) -> product.add(base, Math.multiplyExact(power, count)));

        return product.finish();
    }

    static final class Product {

        private final TreeMap<Integer, Long> powers = new TreeMap<>();

        private void add(int base, long power) {
            if (base == 1) {
                return;
            }
            long merged = powers.merge(base, power, Math::addExact);
            if (merged == Long.MIN_VALUE) {
                throw new ArithmeticException("Unrepresentable upgrade exponent");
            }
            if (merged == 0) {
                powers.remove(base);
            }
        }

        void multiply(UpgradeRatio ratio) {
            ratio.factors().forEach(this::add);
        }

        UpgradeRatio finish() {
            if (powers.isEmpty()) {
                return ONE;
            }
            if (powers.size() == 1 || powers.size() == 2 && gcd(powers.firstKey(), powers.lastKey()) == 1) {
                return evaluate(powers);
            }

            // Cancel composite bases exactly before bounded-precision powers. For
            // example, 21^40 and 441^20 must disappear together, even across buses.
            var reduced = new Product();
            powers.forEach(reduced::addPrimeFactors);

            return reduced.powers.isEmpty() ? ONE : evaluate(reduced.powers);
        }

        // Factor each distinct int base once. The exponent is never expanded.
        private void addPrimeFactors(int base, long power) {
            for (int divisor = 2; (long) divisor * divisor <= base; divisor = divisor == 2 ? 3 : divisor + 2) {
                while (base % divisor == 0) {
                    add(divisor, power);
                    base /= divisor;
                }
            }
            add(base, power);
        }
    }

    private static UpgradeRatio evaluate(Map<Integer, Long> powers) {
        if (powers.size() > MAX_FACTORS) {
            throw new IllegalArgumentException("Too many distinct upgrade factors");
        }
        var factors = Map.copyOf(powers);
        for (int precision = DecimalProduct.INITIAL_PRECISION;; precision = DecimalProduct.refine(precision)) {
            var top = DecimalProduct.UNIT;
            var bottom = DecimalProduct.UNIT;
            for (var factor : powers.entrySet()) {
                long power = factor.getValue();
                if (power > 0) {
                    top = top.timesPower(factor.getKey(), power, precision);
                } else {
                    bottom = bottom.timesPower(factor.getKey(), Math.negateExact(power), precision);
                }
            }
            long shift = Math.subtractExact(top.exponent(), bottom.exponent());
            // Test even the extreme cases against outward bounds. Only scale by
            // small constants here, regardless of the size of the original power.
            if (shift < -2 && top.upper().compareTo(bottom.lower().movePointRight(1)) <= 0) {
                return new UpgradeRatio(factors, new Hundredths(0, 1), null);
            }
            if (shift > 19 && top.lower().movePointRight(1).compareTo(bottom.upper()) >= 0) {
                return scientificDisplay(factors, top, bottom, shift);
            }
            if (shift < -2 || shift > 19) {
                continue;
            }
            BigDecimal low = truncate(top.lower(), bottom.upper(), (int) shift);
            if (low.compareTo(MAX_FEE) > 0) {
                return scientificDisplay(factors, top, bottom, shift);
            }
            if (top.exact() && bottom.exact() || low.compareTo(truncate(top.upper(), bottom.lower(), (int) shift)) == 0) {
                long whole = low.setScale(0, RoundingMode.DOWN).longValueExact();
                int cents = low.remainder(BigDecimal.ONE).movePointRight(2).intValueExact();

                return new UpgradeRatio(factors, new Hundredths(whole, cents), null);
            }
        }
    }

    private static BigDecimal truncate(BigDecimal top, BigDecimal bottom, int shift) {
        return top.scaleByPowerOfTen(shift).divide(bottom, 2, RoundingMode.DOWN).max(MINIMUM);
    }

    private static UpgradeRatio scientificDisplay(Map<Integer, Long> factors, DecimalProduct top, DecimalProduct bottom, long shift) {
        // Reserve two places for the quotient of the normalized significands.
        long exponent = shift - 2;
        var low = truncate(top.lower(), bottom.upper(), 2);
        long digits = low.movePointRight(2).longValueExact();
        if (low.compareTo(truncate(top.upper(), bottom.lower(), 2)) != 0) {
            // Cancel powers of ten to resolve exact boundaries such as 10^N.
            var scaled = new Product();
            factors.forEach(scaled::add);
            scaled.add(10, -exponent);
            var leading = scaled.finish().value;
            digits = 100 * leading.whole + leading.cents;
        }
        while (digits >= 1000) {
            digits /= 10;
            exponent = Math.incrementExact(exponent);
        }

        return new UpgradeRatio(factors, null, new Display(digits / 100, (int) (digits % 100), exponent));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof UpgradeRatio ratio && Objects.equals(powers, ratio.powers) && Objects.equals(value, ratio.value);
    }

    @Override
    public int hashCode() {
        return powers == null ? value.hashCode() : powers.hashCode();
    }

    @Override
    public String toString() {
        return display().toString();
    }
}
