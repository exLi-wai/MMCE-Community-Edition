package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.network.MachineNetwork;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;
import static com.lw.modularmachine.network.machine.MachinePayloads.ResourceHatchActionPayload;

/**
 * Server menu actions; called only from the existing enqueued payload handlers.
 */
public final class MachinePayloadActions {

    private MachinePayloadActions() {}

    public static void handleResourceAction(ResourceHatchActionPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || player.isSpectator() || !(player.containerMenu instanceof MachineResourceMenu menu) || !menu.stillValid(player) || !menu.hatch().getBlockPos().equals(payload.position())) {
            return;
        }
        menu.interact(player, payload.hand());
    }

    public static void handleFactoryAction(FactoryThreadActionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof FactoryControllerMenu menu) {
            var result = menu.handleAction(player, payload);
            if (result != null && player.containerMenu == menu && menu.stillValid(player)) {
                MachineNetwork.sendToPlayer(player, MachinePayloads.FACTORY_RESULT_TYPE, result);
            }
        }
    }
}
