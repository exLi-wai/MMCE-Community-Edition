package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.lw.modularmachine.util.math.ExactIntegers;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.PrimitiveCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.HashMap;
import java.util.List;
import java.util.function.LongUnaryOperator;

/** Exact scalar claims at start, each paid tick, and completion. */
public record BufferedAmountRecipeData(
                                       List<Amount> inputs,
                                       List<Amount> outputs,
                                       List<Amount> perTickInputs,
                                       List<Amount> perTickOutputs) {

    public static final BufferedAmountRecipeData NONE = new BufferedAmountRecipeData(0, 0);

    static final Codec<Long> AMOUNT = new PrimitiveCodec<>() {

        @Override
        public <T> DataResult<Long> read(DynamicOps<T> ops, T input) {
            return ops.getNumberValue(input).flatMap(number -> {
                try {
                    long amount = ExactIntegers.longValueExact(number);
                    return amount > 0 ? DataResult.success(amount) : DataResult.error(() -> "Amount must be positive");
                } catch (ArithmeticException | NumberFormatException invalid) {
                    return DataResult.error(() -> "Expected an exact long amount");
                }
            });
        }

        @Override
        public <T> T write(DynamicOps<T> ops, Long value) {
            return ops.createLong(value);
        }
    };

    public record Amount(long amount, String selector) {

        public static final Codec<Amount> CODEC = RecordCodecBuilder
                .create(
                        instance -> instance
                                .group(
                                        AMOUNT.fieldOf("amount").forGetter(Amount::amount),
                                        Codec.STRING.optionalFieldOf("selector", "").forGetter(Amount::selector))
                                .apply(instance, Amount::new));

        public Amount {
            if (amount <= 0) {
                throw new IllegalArgumentException("Amount must be positive");
            }
            ResourceSelector.require(selector);
        }

        public Amount withAmount(long value) {
            return new Amount(value, selector);
        }

        public Amount withSelector(String value) {
            return new Amount(amount, value);
        }
    }

    public static final Codec<List<Amount>> ROWS = Codec
            .either(AMOUNT, Codec.lazyInitialized(() -> Amount.CODEC).listOf())
            .xmap(value -> value.map(amount -> List.of(new Amount(amount, "")), rows -> rows), Either::right);

    public BufferedAmountRecipeData(long input, long output) {
        this(rows(input), rows(output), List.of(), List.of());
    }

    public BufferedAmountRecipeData {
        inputs = checked(inputs);
        outputs = checked(outputs);
        perTickInputs = checked(perTickInputs);
        perTickOutputs = checked(perTickOutputs);
    }

    public long input() {
        return total(inputs);
    }

    public long output() {
        return total(outputs);
    }

    public long inputPerTick() {
        return total(perTickInputs);
    }

    public long outputPerTick() {
        return total(perTickOutputs);
    }

    public boolean present() {
        return !inputs.isEmpty() || !outputs.isEmpty() || !perTickInputs.isEmpty() || !perTickOutputs.isEmpty();
    }

    public static MapCodec<BufferedAmountRecipeData> codec(String inputField, String outputField) {
        return codec(inputField, outputField, false);
    }

    public static MapCodec<BufferedAmountRecipeData> codec(String inputField, String outputField, boolean ticks) {
        if (!ticks) {
            return RecordCodecBuilder.<BufferedAmountRecipeData>mapCodec(
                    instance -> instance
                            .group(
                                    ROWS.optionalFieldOf(inputField, List.of()).forGetter(BufferedAmountRecipeData::inputs),
                                    ROWS.optionalFieldOf(outputField, List.of()).forGetter(BufferedAmountRecipeData::outputs))
                            .apply(instance, (input, output) -> new BufferedAmountRecipeData(input, output, List.of(), List.of())))
                    .validate(
                            data -> data.perTickInputs.isEmpty() && data.perTickOutputs.isEmpty() ? DataResult
                                    .success(data) : DataResult.error(() -> "Per-tick claims unsupported"));
        }
        return RecordCodecBuilder.<BufferedAmountRecipeData>mapCodec(
                instance -> instance
                        .group(
                                ROWS.optionalFieldOf(inputField, List.of()).forGetter(BufferedAmountRecipeData::inputs),
                                ROWS.optionalFieldOf(outputField, List.of()).forGetter(BufferedAmountRecipeData::outputs),
                                ROWS.optionalFieldOf(inputField + "_per_tick", List.of())
                                        .forGetter(BufferedAmountRecipeData::perTickInputs),
                                ROWS.optionalFieldOf(outputField + "_per_tick", List.of())
                                        .forGetter(BufferedAmountRecipeData::perTickOutputs))
                        .apply(instance, BufferedAmountRecipeData::new))
                .validate(data -> {
                    try {
                        data.checkTotals();
                        return DataResult.success(data);
                    } catch (ArithmeticException overflow) {
                        return DataResult.error(() -> "Buffered amount exceeds long for one selector");
                    }
                });
    }

    public static MapCodec<BufferedAmountRecipeData> inputCodec(String field) {
        return ROWS.optionalFieldOf(field, List.of()).flatXmap(
                rows -> DataResult.success(new BufferedAmountRecipeData(rows, List.of(), List.of(), List.of())),
                data -> data.outputs.isEmpty() && data.perTickInputs.isEmpty() && data.perTickOutputs.isEmpty() ? DataResult
                        .success(data.inputs) : DataResult.error(() -> "Only start inputs are supported"));
    }

    public BufferedAmountRecipeData scaled(int instances) {
        var scaled = mapAmounts(value -> Math.multiplyExact(value, instances));
        scaled.checkTotals();
        return scaled;
    }

    private void checkTotals() {
        for (var rows : List.of(inputs, outputs, perTickInputs, perTickOutputs)) {
            if (rows.size() > 1) {
                var totals = new HashMap<String, Long>();
                for (var row : rows) {
                    totals.merge(row.selector(), row.amount(), Math::addExact);
                }
            }
        }
    }

    public BufferedAmountRecipeData mapAmounts(LongUnaryOperator values) {
        return new BufferedAmountRecipeData(
                map(inputs, values),
                map(outputs, values),
                map(perTickInputs, values),
                map(perTickOutputs, values));
    }

    private static List<Amount> map(List<Amount> rows, LongUnaryOperator values) {
        return rows.stream().map(row -> row.withAmount(values.applyAsLong(row.amount()))).toList();
    }

    private static List<Amount> checked(List<Amount> rows) {
        return List.copyOf(rows);
    }

    private static List<Amount> rows(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("Negative buffered amount");
        }
        return value == 0 ? List.of() : List.of(new Amount(value, ""));
    }

    private static long total(List<Amount> rows) {
        long total = 0;
        for (var row : rows) {
            total = Math.addExact(total, row.amount());
        }
        return total;
    }
}
