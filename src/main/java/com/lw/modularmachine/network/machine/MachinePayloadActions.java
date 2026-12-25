package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.ResourcePortComponent;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.port.MachineResourceMenu;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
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
        var target = menu.port().resources();
        if (menu.port().menuValid(player, target.id())) {
            interact(player, payload.hand(), target);
            PacketDistributor.sendToPlayer(player, MachinePayloads.resourceStatus(menu.port()));
        }
    }

    static boolean interact(ServerPlayer player, InteractionHand hand, ResourcePortComponent target) {
        if (player.isSpectator() || !target.schemaSupported() || target.resourceTransactionInProgress()) {
            return false;
        }
        if (target.kind().resource() == ResourceType.FLUID) {
            return target.fluids().interact(player, hand);
        }
        return target.kind().resource() == ResourceType.CHEMICAL && ChemicalPlatform.interact(player, hand, target);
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
