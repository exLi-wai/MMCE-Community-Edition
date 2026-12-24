package com.lw.modularmachine.integration.kubejs;

import com.lw.modularmachine.api.recipe.RecipeDecimals;
import com.lw.modularmachine.util.math.ExactIntegers;

/**
 * Internal conversions performed before Rhino can coerce a number or string.
 */
public final class KubeJSNumbers {

    private KubeJSNumbers() {}

    public static int integer(Object source, String field, int minimum) {
        return ExactIntegers.intValueExact(source, field, minimum);
    }

    public static double coefficient(Object source) {
        return RecipeDecimals.scriptValue(source, false);
    }

    public static double probability(Object source) {
        return RecipeDecimals.scriptValue(source, true);
    }
}
