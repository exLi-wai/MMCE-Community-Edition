package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.machine.controller.script.ControllerScriptStateOwner;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads.Update;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Menu-local replica. The controller alone owns the persistent script state. */
final class ControllerGuiDataSync {

    private final int containerId;
    private final ControllerScriptStateOwner owner;
    private Update latest;
    private Update visible;
    private ResourceLocation lastSentMachine;
    private String lastSentData;

    ControllerGuiDataSync(int containerId, ControllerScriptStateOwner owner) {
        this.containerId = containerId;
        this.owner = owner;
    }

    String customData() {
        refreshForMachine();
        return visible == null ? "{}" : visible.customData();
    }

    void accept(Update update) {
        var level = owner.structureLevel();
        if (level == null || !update.dimension().equals(level.dimension().location())) {
            return;
        }
        if (update.containerId() != containerId || !update.position().equals(owner.structurePosition())) {
            return;
        }
        latest = update;
        refreshForMachine();
    }

    // A budgeted block entity update can lag behind the menu. Keep the latest snapshot across temporary ID mismatches.
    private void refreshForMachine() {
        var machine = owner.structureMachineId();
        if (latest != null && latest.machine().equals(machine)) {
            visible = latest;
        } else if (visible != null && !visible.machine().equals(machine)) {
            visible = null;
        }
    }

    void sendIfChanged(ServerPlayer viewer) {
        var machine = owner.structureMachineId();
        String data = owner.scriptStateAvailable() ? owner.scriptState().snapshot().customData() : "{}";
        if (machine.equals(lastSentMachine) && data.equals(lastSentData)) {
            return;
        }
        var update = new Update(
                containerId,
                owner.structureLevel().dimension().location(),
                owner.structurePosition(),
                machine,
                data);
        MachineNetwork.sendToPlayer(viewer, ControllerGuiDataPayloads.TYPE, update);
        lastSentMachine = machine;
        lastSentData = data;
    }
}
