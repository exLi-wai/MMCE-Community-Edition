package com.lw.modularmachine.machine.recipe.routing;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.HatchKind;

/**
 * Only resources with item, fluid or chemical prototypes participate in
 * ingredient groups and timed IO.
 */
public final class RecipeHatchKinds {

    private RecipeHatchKinds() {}

    public static HatchKind ingredientInput(String resource) {
        return require(resource, true, "Unsupported ingredient group resource");
    }

    public static HatchKind trigger(String resource, RecipeModifier.Io io) {
        return require(resource, io == RecipeModifier.Io.INPUT, "Unsupported trigger resource");
    }

    private static HatchKind require(String resource, boolean input, String unsupportedMessage) {
        return switch (resource) {
            case "item" -> input ? HatchKind.ITEM_INPUT : HatchKind.ITEM_OUTPUT;
            case "fluid" -> input ? HatchKind.FLUID_INPUT : HatchKind.FLUID_OUTPUT;
            case "chemical" -> input ? HatchKind.CHEMICAL_INPUT : HatchKind.CHEMICAL_OUTPUT;
            default -> throw new IllegalArgumentException(unsupportedMessage);
        };
    }
}
