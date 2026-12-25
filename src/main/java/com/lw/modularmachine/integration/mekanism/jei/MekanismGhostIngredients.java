package com.lw.modularmachine.integration.mekanism.jei;

import com.lw.modularmachine.machine.network.NetworkHatchResource;

import mekanism.api.chemical.ChemicalStack;
import mekanism.client.recipe_viewer.jei.MekanismJEI;
import mezz.jei.api.ingredients.IIngredientType;

import java.util.Optional;

/**
 * Loaded only when Mekanism is present; optional chemical types stay in this
 * adapter.
 */
public final class MekanismGhostIngredients {

    private MekanismGhostIngredients() {}

    public static <I> Optional<NetworkHatchResource> convert(IIngredientType<I> type, I ingredient) {
        if (!type.equals(MekanismJEI.TYPE_CHEMICAL) || !(ingredient instanceof ChemicalStack stack) || stack.isEmpty()) {
            return Optional.empty();
        }
        var key = stack.getChemicalHolder().getKey();

        return key == null ? Optional.empty() : Optional.of(new NetworkHatchResource.Chemical(key.location()));
    }
}
