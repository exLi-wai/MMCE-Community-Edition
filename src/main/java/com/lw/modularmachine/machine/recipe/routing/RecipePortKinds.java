package com.lw.modularmachine.machine.recipe.routing;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.PortKind;

/**
 * Only resources with item, fluid or chemical prototypes participate in
 * ingredient groups and timed IO.
 */
public final class RecipePortKinds {

    private RecipePortKinds() {}

    public static PortKind ingredientInput(String resource) {
        return require(resource, true, "Unsupported ingredient group resource");
    }

    public static PortKind trigger(String resource, RecipeModifier.Io io) {
        return require(resource, io == RecipeModifier.Io.INPUT, "Unsupported trigger resource");
    }

    private static PortKind require(String resource, boolean input, String unsupportedMessage) {
        return switch (resource) {
            case "item" -> input ? PortKind.ITEM_INPUT : PortKind.ITEM_OUTPUT;
            case "fluid" -> input ? PortKind.FLUID_INPUT : PortKind.FLUID_OUTPUT;
            case "chemical" -> input ? PortKind.CHEMICAL_INPUT : PortKind.CHEMICAL_OUTPUT;
            default -> throw new IllegalArgumentException(unsupportedMessage);
        };
    }
}
