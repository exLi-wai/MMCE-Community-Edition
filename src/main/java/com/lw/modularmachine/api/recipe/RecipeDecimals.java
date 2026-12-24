package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.util.math.ExactIntegers;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.PrimitiveCodec;

import java.math.BigDecimal;

/** Decimal declaration contract for coefficients and probability bases. */
public final class RecipeDecimals {

    public static final Codec<Double> COEFFICIENT = new DecimalCodec(false);
    public static final Codec<Double> PROBABILITY = new DecimalCodec(true);

    private RecipeDecimals() {}

    /** Numeric script values and decimal text share one lossless conversion. */
    public static double scriptValue(Object source, boolean probability) {
        String field = probability ? "chance" : "value";
        return checked(number(source, field), probability, field);
    }

    private static Number number(Object source, String field) {
        if (source instanceof Number number) {
            if (ExactIntegers.unsafeFloatingInteger(number)) {
                throw new IllegalArgumentException(field + " exceeds the safe JS integer range, use decimal text");
            }
            return number;
        }
        if (source instanceof CharSequence text) {
            try {
                return new BigDecimal(text.toString());
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException(field + " requires decimal text", invalid);
            }
        }
        throw new IllegalArgumentException(field + " requires a number or decimal text");
    }

    public static double checked(Number source, boolean probability, String field) {
        final BigDecimal exact;
        try {
            exact = source instanceof BigDecimal decimal ? decimal : new BigDecimal(source.toString());
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(field + " requires a finite decimal", invalid);
        }
        if (probability && (exact.signum() < 0 || exact.compareTo(BigDecimal.ONE) > 0)) {
            throw new IllegalArgumentException(field + " must be within 0..1");
        }
        double converted = exact.doubleValue();
        if (!Double.isFinite(converted) || converted == 0 && exact.signum() != 0) {
            throw new IllegalArgumentException(field + " overflows or underflows double");
        }
        if (exact.compareTo(BigDecimal.valueOf(converted)) != 0) {
            throw new IllegalArgumentException(field + " loses decimal precision when converted to double");
        }

        return converted;
    }

    private record DecimalCodec(boolean probability) implements PrimitiveCodec<Double> {

        @Override
        public <T> DataResult<Double> read(DynamicOps<T> ops, T input) {
            return ops.getNumberValue(input).flatMap(number -> {
                try {
                    return DataResult.success(checked(number, probability, probability ? "chance" : "value"));
                } catch (IllegalArgumentException invalid) {
                    return DataResult.error(invalid::getMessage);
                }
            });
        }

        @Override
        public <T> T write(DynamicOps<T> ops, Double value) {
            return ops.createDouble(value);
        }
    }
}
