package com.lw.modularmachine.api.recipe;

import com.mojang.serialization.Codec;

/** Allocation policy for one logical item input, independent of its matcher. */
public enum ItemAllocationMode {

    AUTO("auto"),
    MIXED("mixed"),
    SINGLE_KEY("single_key");

    public static final Codec<ItemAllocationMode> CODEC = Codec.STRING.xmap(ItemAllocationMode::parse, ItemAllocationMode::serialized);
    private final String serialized;

    ItemAllocationMode(String serialized) {
        this.serialized = serialized;
    }

    public String serialized() {
        return serialized;
    }

    public static ItemAllocationMode parse(String text) {
        for (var value : values()) {
            if (value.serialized.equals(text)) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unknown item allocation policy: " + text);
    }

    public ItemAllocationMode effective(boolean prototypeCallback) {
        if (this == MIXED && prototypeCallback) {
            throw new IllegalArgumentException("Mixed item allocation does not support prototype callbacks");
        }
        return this == AUTO ? (prototypeCallback ? SINGLE_KEY : MIXED) : this;
    }
}
