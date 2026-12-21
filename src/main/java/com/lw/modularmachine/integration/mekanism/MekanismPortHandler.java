package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;

/**
 * Physical Chemical capability; mutations use the port's existing guarded
 * storage.
 */
record MekanismPortHandler(MachinePortBlockEntity port) implements IChemicalHandler {
  @Override
  public int getChemicalTanks() {
    return port.resources().autoTransferBusy() ? 0 : 1;
  }

  @Override
  public ChemicalStack getChemicalInTank(int tank) {
    return tank == 0
        && port.resources().schemaSupported()
        && !port.resources().autoTransferBusy() ? MekanismChemicalStacks
            .stack(port.resources().chemicalTank().getStack()) : ChemicalStack.EMPTY;
  }

  @Override
  public void setChemicalInTank(int tank, ChemicalStack stack) {
    throw new UnsupportedOperationException("Chemical hatch capabilities require insert/extract operations");
  }

  @Override
  public long getChemicalTankCapacity(int tank) {
    return tank == 0 && !port.resources().autoTransferBusy() ? port.resources().chemicalTank().getCapacity() : 0;
  }

  @Override
  public boolean isValid(int tank, ChemicalStack stack) {
    return tank == 0
        && port.resources().schemaSupported()
        && !port.resources().autoTransferBusy()
        && port.resources().kind().isInput()
        && !stack.isEmpty();
  }

  @Override
  public ChemicalStack insertChemical(int tank, ChemicalStack resource, Action action) {
    if (!isValid(tank, resource) || !MekanismChemicalContainers.current(port)) {
      return resource;
    }
    long accepted = port.resources().chemicalTank().fill(MekanismChemicalStacks.data(resource), action.simulate());

    return accepted == 0 ? resource : resource.copyWithAmount(resource.getAmount() - accepted);
  }

  @Override
  public ChemicalStack extractChemical(int tank, long amount, Action action) {
    if (tank != 0
        || port.resources().kind().isInput()
        || !port.resources().schemaSupported()
        || port.resources().autoTransferBusy()
        || !MekanismChemicalContainers.current(port)) {
      return ChemicalStack.EMPTY;
    }

    return MekanismChemicalStacks.stack(port.resources().chemicalTank().drain(amount, action.simulate()));
  }
}
