package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.machine.component.ChemicalStorageComponent;

import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;

/**
 * Optional chemical capability over the same indexed storage used by
 * transactions.
 */
record MekanismPortHandler(ChemicalStorageComponent storage) implements IChemicalHandler {

    @Override
    public int getChemicalTanks() {
        return storage.exposedTanks();
    }

    @Override
    public ChemicalStack getChemicalInTank(int tank) {
        return tank >= 0 && tank < getChemicalTanks() ? MekanismChemicalStacks
                .stack(storage.tank(tank).getStack()) : ChemicalStack.EMPTY;
    }

    @Override
    public void setChemicalInTank(int tank, ChemicalStack stack) {
        throw new UnsupportedOperationException("Chemical capabilities require insert/extract operations");
    }

    @Override
    public long getChemicalTankCapacity(int tank) {
        return tank >= 0 && tank < getChemicalTanks() ? storage.tank(tank).getCapacity() : 0;
    }

    @Override
    public boolean isValid(int tank, ChemicalStack stack) {
        return storage.acceptsInput(tank) && !stack.isEmpty();
    }

    @Override
    public ChemicalStack insertChemical(int tank, ChemicalStack resource, Action action) {
        if (!isValid(tank, resource)) {
            return resource;
        }
        long accepted = storage.insert(tank, MekanismChemicalStacks.data(resource), action.simulate());
        return accepted == 0 ? resource : resource.copyWithAmount(resource.getAmount() - accepted);
    }

    @Override
    public ChemicalStack extractChemical(int tank, long amount, Action action) {
        return MekanismChemicalStacks.stack(storage.extract(tank, amount, action.simulate()));
    }
}
