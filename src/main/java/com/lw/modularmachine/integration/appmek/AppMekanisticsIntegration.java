package com.lw.modularmachine.integration.appmek;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.machine.network.NetworkHatchResource;

import appeng.api.stacks.AEKey;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalStack;

/** Internal Chemical key bridge, loaded only with AE2, Mekanism and AppMek. */
public final class AppMekanisticsIntegration {

    private AppMekanisticsIntegration() {}

    public static AEKey key(ChemicalStackData value) {
        if (value.isEmpty()) {
            return null;
        }
        var holder = MekanismAPI.CHEMICAL_REGISTRY.getHolder(value.chemical())
                .filter(chemical -> !chemical.is(MekanismAPI.EMPTY_CHEMICAL_KEY))
                .orElseThrow(() -> new IllegalArgumentException("Unknown chemical: " + value.chemical()));

        return MekanismKey.of(new ChemicalStack(holder, 1));
    }

    public static NetworkHatchResource resource(AEKey value) {
        if (!(value instanceof MekanismKey chemical) || chemical.getStack().isEmpty()) {
            return null;
        }
        var identity = new ChemicalStackData(chemical.getId(), 1);

        return chemical.equals(key(identity)) ? new NetworkHatchResource.Chemical(identity.chemical()) : null;
    }
}
