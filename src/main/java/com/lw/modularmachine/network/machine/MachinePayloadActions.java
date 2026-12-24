package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.port.MachineResourceMenu;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;
import static com.lw.modularmachine.network.machine.MachinePayloads.ResourcePortActionPayload;

/**
 * Server menu actions; called only from the existing enqueued payload handlers.
 */
final class MachinePayloadActions {

    private MachinePayloadActions() {}

    static void handleResourceAction(ResourcePortActionPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || player.isSpectator() || !(player.containerMenu instanceof MachineResourceMenu menu) || !menu.stillValid(player) || !menu.port().getBlockPos().equals(payload.position())) {
            return;
        }
        if (menu.port().resources().kind().resource() == ResourceType.FLUID) {
            menu.port().resources().fluids().interact(player, payload.hand());
        } else if (menu.port().resources().kind().resource() == ResourceType.CHEMICAL) {
            ChemicalPlatform.interact(player, payload.hand(), menu.port());
        } else {
            return;
        }
        PacketDistributor.sendToPlayer(player, MachinePayloads.resourceStatus(menu.port()));
    }

    static void handleFactoryAction(FactoryThreadActionPayload payload, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof FactoryControllerMenu menu) {
            var result = menu.handleAction(player, payload);
            if (result != null && player.containerMenu == menu && menu.stillValid(player)) {
                PacketDistributor.sendToPlayer(player, result);
            }
        }
    }
}
