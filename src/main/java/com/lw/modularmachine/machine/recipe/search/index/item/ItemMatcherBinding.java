package com.lw.modularmachine.machine.recipe.search.index.item;

import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import java.util.Objects;

/** One reverse-index membership, with exact component identity when required. */
public record ItemMatcherBinding(ItemResourceKey condition) {

    public ItemMatcherBinding {
        Objects.requireNonNull(condition, "condition");
    }

    public boolean matches(ItemResourceKey physical) {
        return condition.matchesKey(physical);
    }
}
