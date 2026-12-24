package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Internal immutable Chemical resource identity; no external registry or world
 * access.
 */
public record ChemicalResourceKey(ResourceLocation chemical, String selector) {

    public ChemicalResourceKey {
        Objects.requireNonNull(chemical);
        ResourceSelector.require(selector);
    }

    public ChemicalStackData amount(long amount) {
        return new ChemicalStackData(chemical, amount);
    }
}
