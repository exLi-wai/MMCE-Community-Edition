package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.resources.ResourceLocation;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongUnaryOperator;

/** Exact registry-keyed claims, retaining each physical hatch selector. */
public record KeyedAmountRecipeData(List<Amount> inputRows, List<Amount> outputRows) {

    public static final KeyedAmountRecipeData NONE = new KeyedAmountRecipeData(Map.of(), Map.of());
    public static final ResourceLocation ANY_STARLIGHT = ResourceLocation.fromNamespaceAndPath("mmcece", "any");

    public record Amount(ResourceLocation key, long amount, String selector) {

        public static final Codec<Amount> CODEC = RecordCodecBuilder
                .create(
                        instance -> instance
                                .group(
                                        ResourceLocation.CODEC.fieldOf("key").forGetter(Amount::key),
                                        BufferedAmountRecipeData.AMOUNT.fieldOf("amount").forGetter(Amount::amount),
                                        Codec.STRING.optionalFieldOf("selector", "").forGetter(Amount::selector))
                                .apply(instance, Amount::new));

        public Amount {
            if (key == null || amount <= 0) {
                throw new IllegalArgumentException("Invalid keyed amount");
            }
            ResourceSelector.require(selector);
        }

        public Amount withAmount(long value) {
            return new Amount(key, value, selector);
        }

        public Amount withSelector(String value) {
            return new Amount(key, amount, value);
        }
    }

    private static final Codec<List<Amount>> ROWS = Codec
            .either(
                    Codec.unboundedMap(ResourceLocation.CODEC, BufferedAmountRecipeData.AMOUNT),
                    Codec.lazyInitialized(() -> Amount.CODEC).listOf())
            .xmap(value -> value.map(KeyedAmountRecipeData::rows, rows -> rows), Either::right);

    public KeyedAmountRecipeData(Map<ResourceLocation, Long> input, Map<ResourceLocation, Long> output) {
        this(rows(input), rows(output));
    }

    public KeyedAmountRecipeData {
        inputRows = checked(inputRows);
        outputRows = checked(outputRows);
    }

    public Map<ResourceLocation, Long> input() {
        return totals(inputRows);
    }

    public Map<ResourceLocation, Long> output() {
        return totals(outputRows);
    }

    public static MapCodec<KeyedAmountRecipeData> codec(String key) {
        return RecordCodecBuilder.mapCodec(
                instance -> instance
                        .group(
                                ROWS.optionalFieldOf(key + "_input", List.of()).forGetter(KeyedAmountRecipeData::inputRows),
                                ROWS.optionalFieldOf(key + "_output", List.of()).forGetter(KeyedAmountRecipeData::outputRows))
                        .apply(instance, KeyedAmountRecipeData::new));
    }

    public boolean present() {
        return !inputRows.isEmpty() || !outputRows.isEmpty();
    }

    public KeyedAmountRecipeData scaled(int instances) {
        return mapAmounts(value -> Math.multiplyExact(value, instances));
    }

    public KeyedAmountRecipeData mapAmounts(LongUnaryOperator values) {
        return new KeyedAmountRecipeData(
                inputRows.stream().map(row -> row.withAmount(values.applyAsLong(row.amount()))).toList(),
                outputRows.stream().map(row -> row.withAmount(values.applyAsLong(row.amount()))).toList());
    }

    private static List<Amount> checked(List<Amount> rows) {
        return List.copyOf(rows);
    }

    private static List<Amount> rows(Map<ResourceLocation, Long> values) {
        return values.entrySet().stream().map(entry -> new Amount(entry.getKey(), entry.getValue(), "")).toList();
    }

    private static Map<ResourceLocation, Long> totals(List<Amount> rows) {
        var totals = new LinkedHashMap<ResourceLocation, Long>();
        rows.forEach(row -> totals.merge(row.key(), row.amount(), Math::addExact));
        return Map.copyOf(totals);
    }
}
