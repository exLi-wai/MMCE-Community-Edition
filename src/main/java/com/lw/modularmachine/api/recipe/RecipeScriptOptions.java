package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.PrimitiveCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable display text and pure callback identities; executable functions are
 * never recipe data.
 */
public record RecipeScriptOptions(List<String> tooltips, List<ItemCallbacks> itemCallbacks, boolean loadJei) {

    public static final RecipeScriptOptions NONE = new RecipeScriptOptions(List.of(), List.of());
    public static final MapCodec<RecipeScriptOptions> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                    Codec.STRING.listOf().optionalFieldOf("recipe_tooltips", List.of()).forGetter(RecipeScriptOptions::tooltips),
                    ItemCallbacks.CODEC.listOf().optionalFieldOf("item_callbacks", List.of())
                            .forGetter(RecipeScriptOptions::itemCallbacks),
                    Codec.BOOL.optionalFieldOf("load_jei", true).forGetter(RecipeScriptOptions::loadJei))
                    .apply(instance, RecipeScriptOptions::new));

    public RecipeScriptOptions(List<String> tooltips, List<ItemCallbacks> itemCallbacks) {
        this(tooltips, itemCallbacks, true);
    }

    public RecipeScriptOptions {
        tooltips = List.copyOf(tooltips);
        itemCallbacks = List.copyOf(itemCallbacks);
        for (String line : tooltips) {
            if (line.isBlank() || line.indexOf('\n') >= 0 || line.indexOf('\r') >= 0 || line.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Recipe tooltips require nonempty single lines");
            }
        }

        var rows = new HashSet<String>();
        for (var binding : itemCallbacks) {
            if (!rows.add(binding.io().serialized() + ":" + binding.row())) {
                throw new IllegalArgumentException("Duplicate recipe item callback row");
            }
        }
    }

    public void validateRows(int inputRows, int outputRows) {
        for (var binding : itemCallbacks) {
            int rows = binding.io() == RecipeModifier.Io.INPUT ? inputRows : outputRows;
            if (binding.row() >= rows) {
                throw new IllegalArgumentException("Recipe item callback refers to a missing row");
            }
        }
    }

    public record ItemCallbacks(
                                RecipeModifier.Io io,
                                int row,
                                Optional<ResourceLocation> checker,
                                List<ResourceLocation> modifiers) {

        static final Codec<Integer> ITEM_ROW = new PrimitiveCodec<>() {

            @Override
            public <T> DataResult<Integer> read(DynamicOps<T> ops, T input) {
                return ops.getNumberValue(input).flatMap(number -> {
                    try {
                        int row = Math.toIntExact(ExactIntegers.longValueExact(number));
                        if (row >= 0) {
                            return DataResult.success(row);
                        }
                    } catch (ArithmeticException | NumberFormatException invalid) {
                        return DataResult.error(() -> "Expected an exact item row");
                    }
                    return DataResult.error(() -> "Negative item row");
                });
            }

            @Override
            public <T> T write(DynamicOps<T> ops, Integer value) {
                return ops.createInt(value);
            }
        };

        public static final Codec<ItemCallbacks> CODEC = RecordCodecBuilder.create(
                instance -> instance.group(
                        Codec.STRING.xmap(RecipeModifier.Io::parse, RecipeModifier.Io::serialized).fieldOf("io")
                                .forGetter(ItemCallbacks::io),
                        ITEM_ROW.fieldOf("row").forGetter(ItemCallbacks::row),
                        ResourceLocation.CODEC.optionalFieldOf("checker").forGetter(ItemCallbacks::checker),
                        ResourceLocation.CODEC.listOf().optionalFieldOf("modifiers", List.of()).forGetter(ItemCallbacks::modifiers))
                        .apply(instance, ItemCallbacks::new));

        public ItemCallbacks {
            Objects.requireNonNull(io, "io");
            Objects.requireNonNull(checker, "checker");
            modifiers = List.copyOf(modifiers);
            if (row < 0 || checker.isEmpty() && modifiers.isEmpty() || checker.isPresent() && io != RecipeModifier.Io.INPUT || checker.isPresent() && checker.orElseThrow().toString().length() > 256 || modifiers.stream().anyMatch(id -> id.toString().length() > 256)) {
                throw new IllegalArgumentException("Item checks require input rows and callback identities must be bounded");
            }
            if (modifiers.stream().distinct().count() != modifiers.size()) {
                throw new IllegalArgumentException("Duplicate recipe item modifier in one row");
            }
        }
    }
}
