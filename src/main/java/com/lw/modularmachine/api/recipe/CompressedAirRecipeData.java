package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Optional;

/**
 * Positive air quantities at start and completion. Input quantities with the
 * same minimum pressure share a batch debit.
 */
public record CompressedAirRecipeData(List<Amount> inputs, List<Amount> outputs) {

    public static final CompressedAirRecipeData NONE = new CompressedAirRecipeData(Optional.empty(), Optional.empty());
    private static final Codec<List<Amount>> ROWS = Codec.either(Amount.CODEC, Amount.CODEC.listOf())
            .xmap(value -> value.map(List::of, rows -> rows), Either::right);
    public static final MapCodec<CompressedAirRecipeData> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                    ROWS.optionalFieldOf("compressed_air_input", List.of()).forGetter(CompressedAirRecipeData::inputs),
                    ROWS.optionalFieldOf("compressed_air_output", List.of())
                            .forGetter(CompressedAirRecipeData::outputs))
                    .apply(instance, CompressedAirRecipeData::new));

    public CompressedAirRecipeData(Optional<Amount> input, Optional<Amount> output) {
        this(input.stream().toList(), output.stream().toList());
    }

    public CompressedAirRecipeData {
        inputs = List.copyOf(inputs);
        outputs = List.copyOf(outputs);
    }

    public Optional<Amount> input() {
        return aggregate(inputs);
    }

    public Optional<Amount> output() {
        return aggregate(outputs);
    }

    private static Optional<Amount> aggregate(List<Amount> rows) {
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        long total = 0;
        float pressure = -1;
        for (var row : rows) {
            total = Math.addExact(total, row.air());
            pressure = Math.max(pressure, row.pressure());
        }
        return Optional.of(new Amount(pressure, total));
    }

    public CompressedAirRecipeData scaled(int instances) {
        return new CompressedAirRecipeData(
                inputs.stream().map(amount -> amount.scaled(instances)).toList(),
                outputs.stream().map(amount -> amount.scaled(instances)).toList());
    }

    public record Amount(float pressure, long air, String selector) {

        public static final Codec<Amount> CODEC = RecordCodecBuilder
                .create(
                        instance -> instance
                                .group(
                                        Codec.floatRange(-1, 100).optionalFieldOf("pressure", 0.0F).forGetter(Amount::pressure),
                                        BufferedAmountRecipeData.AMOUNT.fieldOf("air").forGetter(Amount::air),
                                        Codec.STRING.optionalFieldOf("selector", "").forGetter(Amount::selector))
                                .apply(instance, Amount::new));

        public Amount(float pressure, long air) {
            this(pressure, air, "");
        }

        public Amount withSelector(String value) {
            return new Amount(pressure, air, value);
        }

        public Amount {
            ResourceSelector.require(selector);
            if (!Float.isFinite(pressure) || pressure < -1 || pressure > 100 || air < 1) {
                throw new IllegalArgumentException("Invalid compressed air requirement");
            }
        }

        private Amount scaled(int instances) {
            return new Amount(pressure, Math.multiplyExact(air, instances), selector);
        }
    }
}
