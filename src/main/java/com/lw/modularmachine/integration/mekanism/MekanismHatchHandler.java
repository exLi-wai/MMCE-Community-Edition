package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.machine.component.ChemicalStorageComponent;

import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;

import java.util.List;

/**
 * Optional chemical capability over the same indexed storage used by
 * transactions.
 */
record MekanismHatchHandler(List<ChemicalStorageComponent> storages) implements IChemicalHandler {

    MekanismHatchHandler(ChemicalStorageComponent storage) {
        this(List.of(storage));
    }

    @Override
    public int getChemicalTanks() {
        return storages.size() == 1 ? storages.getFirst().exposedTanks() : storages.size();
    }

    @Override
    public ChemicalStack getChemicalInTank(int tank) {
        return tank >= 0 && tank < getChemicalTanks() ? MekanismChemicalStacks
                .stack(storages.get(tank).tank(0).getStack()) : ChemicalStack.EMPTY;
    }

    @Override
    public void setChemicalInTank(int tank, ChemicalStack stack) {
        throw new UnsupportedOperationException("Chemical capabilities require insert/extract operations");
    }

    @Override
    public long getChemicalTankCapacity(int tank) {
        return tank >= 0 && tank < getChemicalTanks() ? storages.get(tank).tank(0).getCapacity() : 0;
    }

    @Override
    public boolean isValid(int tank, ChemicalStack stack) {
        return tank >= 0 && tank < getChemicalTanks() && storages.get(tank).acceptsInput(0) && !stack.isEmpty();
    }

    @Override
    public ChemicalStack insertChemical(int tank, ChemicalStack resource, Action action) {
        if (!isValid(tank, resource)) {
            return resource;
        }
        long accepted = storages.get(tank).insert(0, MekanismChemicalStacks.data(resource), action.simulate());
        return accepted == 0 ? resource : resource.copyWithAmount(resource.getAmount() - accepted);
    }

    @Override
    public ChemicalStack extractChemical(int tank, long amount, Action action) {
        if (tank < 0 || tank >= getChemicalTanks()) {
            return ChemicalStack.EMPTY;
        }
        return MekanismChemicalStacks.stack(storages.get(tank).extract(0, amount, action.simulate()));
    }
}
