package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.util.math.ExactIntegers;

import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.Objects;

/**
 * One keyed fixed rule; applications are frozen after multiplying its source
 * stack.
 */
public record UpgradeModifierRule(boolean stackAble, String modifierKey, RecipeModifier modifier, int applications) {

    public UpgradeModifierRule(boolean stackAble, String modifierKey, RecipeModifier modifier) {
        this(stackAble, modifierKey, modifier, 1);
    }

    public UpgradeModifierRule(boolean stackAble, String modifierKey, RecipeModifier modifier, Object applications) {
        this(stackAble, modifierKey, modifier, ExactIntegers.intValueExact(applications, "applications", 1));
    }

    @HideFromJS
    public UpgradeModifierRule {
        Objects.requireNonNull(modifierKey, "modifierKey");
        Objects.requireNonNull(modifier, "modifier");
        if (modifierKey.isBlank() || applications < 1 || !stackAble && applications != 1) {
            throw new IllegalArgumentException("Invalid keyed upgrade modifier");
        }
    }

    public UpgradeModifierRule multipliedBy(Object countValue) {
        int count = ExactIntegers.intValueExact(countValue, "Upgrade stack count", 1);
        return new UpgradeModifierRule(
                stackAble,
                modifierKey,
                modifier,
                stackAble ? Math.multiplyExact(applications, count) : 1);
    }
}
