package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.capabilities.Capabilities;

/**
 * Container callbacks operate on a detached item before the hatch and held item
 * are committed together.
 */
final class MekanismChemicalContainers {

    private MekanismChemicalContainers() {}

    static boolean current(ResourceHatchComponent hatch) {
        if (!(hatch.owner().getLevel() instanceof ServerLevel level)) {
            return false;
        }
        ServerThreadGuard.require(level, "Chemical capability access");

        return !hatch.owner().isRemoved() && level.hasChunkAt(hatch.owner().getBlockPos()) && level.getBlockEntity(hatch.owner().getBlockPos()) == hatch.owner() && hatch.host().hatchChannel(hatch.id()).orElse(null) == hatch;
    }

    static boolean interact(Player player, InteractionHand hand, ResourceHatchComponent hatch) {
        if (!(hatch.owner().getLevel() instanceof ServerLevel level)) {
            return false;
        }
        ServerThreadGuard.require(level, "Chemical container interaction");
        if (player.level() != level || !current(hatch) || !hatch.schemaSupported() || hatch.kind().resource() != ResourceType.CHEMICAL || hatch.resourceTransactionInProgress() || player.distanceToSqr(Vec3.atCenterOf(hatch.owner().getBlockPos())) > 64) {
            return false;
        }
        var original = player.getItemInHand(hand);
        if (original.isEmpty() || original.getCount() != 1) {
            return false;
        }
        long revision = hatch.resourceRevision();
        var before = original.copy();
        var prepared = before.copy();
        var handler = Capabilities.CHEMICAL.getCapability(prepared);
        int tanks = handler == null ? 0 : handler.getChemicalTanks();
        if (tanks < 1) {
            return false;
        }
        var transfer = ChemicalStackData.EMPTY;
        boolean intoHatch = false;
        for (int tank = 0; tank < tanks; tank++) {
            var contained = handler.getChemicalInTank(tank).copy();
            if (contained.isEmpty()) {
                continue;
            }
            long accepted = hatch.chemicalTank().simulateFill(MekanismChemicalStacks.data(contained));
            if (accepted == 0) {
                continue;
            }
            var removed = handler.extractChemical(tank, accepted, Action.EXECUTE);
            if (removed.getAmount() <= 0 || removed.getAmount() > accepted || !ChemicalStack.isSameChemical(removed, contained)) {
                return false;
            }
            transfer = MekanismChemicalStacks.data(removed);
            intoHatch = true;
            break;
        }
        if (transfer.isEmpty()) {
            var stored = hatch.chemicalTank().getStack();
            if (stored.isEmpty()) {
                return false;
            }
            var offered = MekanismChemicalStacks.stack(stored);
            var remainder = handler.insertChemical(offered.copy(), Action.EXECUTE);
            if (remainder.getAmount() < 0 || remainder.getAmount() > offered.getAmount() || !remainder.isEmpty() && !ChemicalStack.isSameChemical(offered, remainder)) {
                return false;
            }
            transfer = stored.withAmount(stored.amount() - remainder.getAmount());
            if (transfer.isEmpty()) {
                return false;
            }
        }
        if (!current(hatch) || !hatch.schemaSupported() || hatch.resourceRevision() != revision || player.getItemInHand(hand) != original || !ItemStack.matches(original, before) || prepared.getCount() != 1) {
            return false;
        }
        var lease = hatch.chemicals().acquire(revision, 0);
        boolean committed = false;
        try {
            if (!(intoHatch ? lease.fillExact(transfer) : lease.drainExact(transfer))) {
                return false;
            }
            if (hand == InteractionHand.MAIN_HAND) {
                player.getInventory().items.set(player.getInventory().selected, prepared);
            } else {
                player.getInventory().offhand.set(0, prepared);
            }
            committed = true;
        } finally {
            lease.resolve(committed);
        }
        lease.publish();
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();

        return true;
    }
}
