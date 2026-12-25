package com.lw.modularmachine.integration.mekanism.emi;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.network.NetworkHatchResource;

import dev.emi.emi.api.stack.EmiStack;
import mekanism.api.IMekanismAccess;
import mekanism.api.MekanismAPI;

import java.util.Optional;

public final class MekanismEmiIngredients {

    private MekanismEmiIngredients() {}

    public static EmiStack stack(ChemicalRequirement row) {
        return MekanismAPI.CHEMICAL_REGISTRY.getHolder(row.chemical())
                .filter(holder -> !holder.is(MekanismAPI.EMPTY_CHEMICAL_KEY))
                .map(holder -> IMekanismAccess.INSTANCE.emiHelper().createEmiStack(holder, row.amount()))
                .orElse(EmiStack.EMPTY);
    }

    public static Optional<NetworkHatchResource> chemical(EmiStack stack) {
        return IMekanismAccess.INSTANCE.emiHelper().asChemicalStack(stack).filter(chemical -> !chemical.isEmpty())
                .flatMap(chemical -> chemical.getChemicalHolder().unwrapKey())
                .map(key -> new NetworkHatchResource.Chemical(key.location()));
    }
}
