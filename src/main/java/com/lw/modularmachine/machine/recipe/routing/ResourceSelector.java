package com.lw.modularmachine.machine.recipe.routing;

import com.lw.modularmachine.api.DefinitionNames;

/**
 * Disjoint resource groups. Empty means the unlabelled group, never a wildcard.
 */
public final class ResourceSelector {

    public static final int MAX_LENGTH = DefinitionNames.MAX_LENGTH;

    private ResourceSelector() {}

    public static String require(String value) {
        if (!DefinitionNames.validSelector(value)) {
            throw new IllegalArgumentException("Invalid resource selector");
        }

        return value;
    }
}
