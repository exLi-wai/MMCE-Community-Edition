package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import com.lw.modularmachine.machine.structure.StructureService;
import net.minecraft.server.level.ServerLevel;

/**
 * Legacy exact energy-throughput operation, bound port cache and transfer
 * telemetry.
 */
public final class ControllerEnergyTransfer {
  public interface Host {
    StructureService.Registration registration();
    boolean canCommitProduction();
    boolean revalidateProduction(StructureService.Registration registration);
    void markChanged();
  }
  private final Host host;
  private MachinePortBlockEntity input;
  private MachinePortBlockEntity output;
  private long successfulTransfers;
  private boolean transferredThisTick;
  private long bindingRebuilds;

  public ControllerEnergyTransfer(Host host) {
    this.host = host;
  }
  public void beginTick() {
    transferredThisTick = false;
  }
  public void detach() {
    input = null;
    output = null;
  }
  public boolean transferred() {
    return transferredThisTick;
  }
  public long successfulTransfers() {
    return successfulTransfers;
  }
  public long bindingRebuilds() {
    return bindingRebuilds;
  }
  public void restoreTransfers(long value) {
    successfulTransfers = Math.max(0, value);
  }

  public void advance(ServerLevel server, StructureService.Registration ticket, long amount) {
    var roles = ticket.roles();
    if (roles.energyInput() == null
        || roles.energyOutput() == null
        || !(server.getBlockEntity(roles.energyInput()) instanceof MachinePortBlockEntity foundInput)
        || !(server.getBlockEntity(ticket.roles().energyOutput()) instanceof MachinePortBlockEntity foundOutput)
        || foundInput.resources().kind() != PortKind.ENERGY_INPUT
        || foundOutput.resources().kind() != PortKind.ENERGY_OUTPUT
        || !foundInput.resources().schemaSupported()
        || !foundOutput.resources().schemaSupported()) {
      detach();
      return;
    }
    if (input != foundInput || output != foundOutput) {
      input = foundInput;
      output = foundOutput;
      bindingRebuilds = addTelemetry(bindingRebuilds, 1);
    }
    var source = input;
    var target = output;
    if (source == null
        || target == null
        || source == target
        || host.registration() != ticket
        || !host.canCommitProduction()) {
      return;
    }
    if (!source.resources().energy().canTransferExactTo(target.resources().energy(), amount)) {
      return;
    }
    if (!host.revalidateProduction(ticket)) {
      return;
    }
    if (ticket.roles() != roles
        || host.registration() != ticket
        || !host.canCommitProduction()
        || server.getBlockEntity(ticket.roles().energyInput()) != source
        || server.getBlockEntity(ticket.roles().energyOutput()) != target) {
      return;
    }
    if (source.resources().energy().transferExactTo(target.resources().energy(), amount)) {
      transferredThisTick = true;
      successfulTransfers = addTelemetry(successfulTransfers, 1);
      host.markChanged();
    }
  }

  private static long addTelemetry(long value, long delta) {
    return Long.MAX_VALUE - value < delta ? Long.MAX_VALUE : value + delta;
  }

}
