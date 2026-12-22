package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.PortResourceAccess;
import com.lw.modularmachine.machine.component.ResourcePortHost;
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
  private ResourcePortHost input;
  private ResourcePortHost output;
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
    if (roles.energyInput() == null || roles.energyOutput() == null) {
      detach();
      return;
    }
    var foundInput = PortResourceAccess.loaded(server, roles.energyInput(), PortKind.ENERGY_INPUT);
    var foundOutput = PortResourceAccess.loaded(server, roles.energyOutput(), PortKind.ENERGY_OUTPUT);
    if (foundInput == null || foundOutput == null) {
      detach();
      return;
    }
    if (input != foundInput || output != foundOutput) {
      input = foundInput;
      output = foundOutput;
      bindingRebuilds = addTelemetry(bindingRebuilds, 1);
    }
    if (foundInput == foundOutput || host.registration() != ticket || !host.canCommitProduction()) {
      return;
    }
    var source = foundInput.resources().energyStorage();
    var target = foundOutput.resources().energyStorage();
    long sourceRevision = source.revision();
    long targetRevision = target.revision();
    if (!source.canTransferExactTo(target, amount) || !host.revalidateProduction(ticket)) {
      return;
    }
    if (ticket.roles() != roles
        || host.registration() != ticket
        || !host.canCommitProduction()
        || PortResourceAccess.loaded(server, roles.energyInput(), PortKind.ENERGY_INPUT) != foundInput
        || PortResourceAccess.loaded(server, roles.energyOutput(), PortKind.ENERGY_OUTPUT) != foundOutput
        || foundInput.resources().energyStorage() != source
        || foundOutput.resources().energyStorage() != target
        || source.revision() != sourceRevision
        || target.revision() != targetRevision) {
      return;
    }
    if (source.transferExactTo(target, amount)) {
      transferredThisTick = true;
      successfulTransfers = addTelemetry(successfulTransfers, 1);
      host.markChanged();
    }
  }

  private static long addTelemetry(long value, long delta) {
    return Long.MAX_VALUE - value < delta ? Long.MAX_VALUE : value + delta;
  }

}
