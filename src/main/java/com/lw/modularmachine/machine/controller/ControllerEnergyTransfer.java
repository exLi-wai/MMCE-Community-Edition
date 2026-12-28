package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.server.level.ServerLevel;

import java.lang.ref.WeakReference;

/**
 * Exact fixed energy transfer after recipe work for both controller roles.
 */
public final class ControllerEnergyTransfer implements MachineComponent {

    private final ControllerServices.Host host;
    // Telemetry remembers identity across a casing repair. Each payment still
    // resolves both loaded hatches and neither reference keeps an unloaded BE alive.
    private WeakReference<ResourceHatchHost> input;
    private WeakReference<ResourceHatchHost> output;
    private long successfulTransfers;
    private boolean inProgress;
    private long lastTransfer = Long.MIN_VALUE;
    private long bindingRebuilds;

    public ControllerEnergyTransfer(ControllerServices.Host host) {
        this.host = host;
    }

    @Override
    public void onContextInvalidated() {
        detach();
    }

    @Override
    public void onMachineUnload() {
        detach();
    }

    private void detach() {
        input = null;
        output = null;
    }

    public boolean transferred(long tick) {
        return lastTransfer == tick;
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

    /**
     * An empty hatch can be filled later in the same tick. Prevent reentry and
     * duplicate payments while allowing a retry after a miss.
     */
    public boolean advance(ServerLevel server, StructureService.Registration ticket) {
        long now = server.getGameTime();
        if (ticket == null || ticket.pattern.definition.energyPerTick() <= 0 || lastTransfer == now || inProgress || host.structureRegistration() != ticket) {
            return false;
        }
        inProgress = true;
        try {
            return host.canCommitProduction() && transfer(server, ticket, now);
        } finally {
            inProgress = false;
        }
    }

    private boolean transfer(ServerLevel server, StructureService.Registration ticket, long now) {
        long amount = ticket.pattern.definition.energyPerTick();
        var roles = ticket.roles();
        var in = roles.energyInputChannel();
        var out = roles.energyOutputChannel();
        if (in == null || out == null || in.position().equals(out.position())) {
            detach();
            return false;
        }
        var inputChannel = HatchResourceAccess.loadedChannel(server, in.position(), in.channelId(), in.kind());
        var outputChannel = HatchResourceAccess.loadedChannel(server, out.position(), out.channelId(), out.kind());
        if (inputChannel == null || outputChannel == null) {
            detach();
            return false;
        }
        var foundInput = inputChannel.host();
        var foundOutput = outputChannel.host();
        if (input == null || !input.refersTo(foundInput) || output == null || !output.refersTo(foundOutput)) {
            input = new WeakReference<>(foundInput);
            output = new WeakReference<>(foundOutput);
            bindingRebuilds = addTelemetry(bindingRebuilds, 1);
        }
        if (foundInput == foundOutput || host.structureRegistration() != ticket || !host.canCommitProduction()) {
            return false;
        }
        var inputResources = inputChannel.resources();
        var outputResources = outputChannel.resources();
        var source = inputResources.energyStorage();
        var target = outputResources.energyStorage();
        long sourceRevision = source.revision();
        long targetRevision = target.revision();
        if (!source.canTransferExactTo(target, amount) || !host.revalidateStructure(ticket)) {
            return false;
        }
        if (ticket.roles() != roles || host.structureRegistration() != ticket || !host.canCommitProduction() ||
                !HatchResourceAccess.current(server, in.position(), foundInput, inputChannel, inputResources) ||
                !HatchResourceAccess.current(server, out.position(), foundOutput, outputChannel, outputResources) ||
                inputResources.energyStorage() != source || outputResources.energyStorage() != target ||
                source.revision() != sourceRevision || target.revision() != targetRevision) {
            return false;
        }
        if (source.transferExactTo(target, amount)) {
            lastTransfer = now;
            successfulTransfers = addTelemetry(successfulTransfers, 1);
            return true;
        }
        return false;
    }

    private static long addTelemetry(long value, long delta) {
        return Long.MAX_VALUE - value < delta ? Long.MAX_VALUE : value + delta;
    }
}
