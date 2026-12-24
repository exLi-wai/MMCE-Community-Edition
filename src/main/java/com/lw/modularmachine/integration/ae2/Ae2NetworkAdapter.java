package com.lw.modularmachine.integration.ae2;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.ae2.NetworkPortBlockEntity;
import com.lw.modularmachine.machine.network.MachineNetworkPlatform;

import appeng.api.stacks.AEKey;

import java.util.function.Function;

/** Runtime network adapter; owns only the optional Chemical key conversion. */
final class Ae2NetworkAdapter implements MachineNetworkPlatform.Adapter {

    private final Function<ChemicalStackData, AEKey> chemicalKeys;

    Ae2NetworkAdapter(Function<ChemicalStackData, AEKey> chemicalKeys) {
        this.chemicalKeys = chemicalKeys;
    }

    @Override
    public MachineNetworkPlatform.Connection create(NetworkPortBlockEntity port) {
        return new Ae2Connection(port, chemicalKeys);
    }

    @Override
    public boolean chemicalAvailable() {
        return chemicalKeys != null;
    }
}
