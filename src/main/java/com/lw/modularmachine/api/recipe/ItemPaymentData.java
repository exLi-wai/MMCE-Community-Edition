package com.lw.modularmachine.api.recipe;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable startup tool operations. */
public final class ItemPaymentData {

    private final List<Tool> tools;
    private final Set<Integer> toolRows;
    public static final ItemPaymentData NONE = new ItemPaymentData(List.of());
    public static final Codec<ItemPaymentData> CODEC = Codec.unboundedMap(
            Codec.STRING.validate(
                    key -> "tools".equals(key) ? DataResult.success(key) : DataResult
                            .error(() -> "Unsupported item_payments." + key)),
            Tool.CODEC.listOf()).xmap(
                    fields -> new ItemPaymentData(fields.getOrDefault("tools", List.of())),
                    data -> data.isEmpty() ? Map.of() : Map.of("tools", data.tools()));

    public ItemPaymentData(List<Tool> tools) {
        this.tools = List.copyOf(tools);
        var rows = new HashSet<Integer>();
        for (var tool : this.tools) {
            if (!rows.add(tool.row())) {
                throw new IllegalArgumentException("Duplicate tool payment row");
            }
        }
        toolRows = Set.copyOf(rows);
    }

    public List<Tool> tools() {
        return tools;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ItemPaymentData data && tools.equals(data.tools);
    }

    @Override
    public int hashCode() {
        return tools.hashCode();
    }

    public boolean isEmpty() {
        return tools.isEmpty();
    }

    public boolean isTool(int row) {
        return toolRows.contains(row);
    }

    public record Tool(int row, int durability) {

        public static final Codec<Tool> CODEC = RecordCodecBuilder.create(
                instance -> instance
                        .group(
                                RecipeScriptOptions.ItemCallbacks.ITEM_ROW.fieldOf("row").forGetter(Tool::row),
                                Codec.intRange(1, Integer.MAX_VALUE).fieldOf("durability").forGetter(Tool::durability))
                        .apply(instance, Tool::new));

        public Tool {
            if (row < 0 || durability < 1) {
                throw new IllegalArgumentException("Tool operations require an input row and positive durability");
            }
        }
    }
}
