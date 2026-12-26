package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.HatchAutoTransfer;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import mekanism.api.Action;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.capabilities.Capabilities;

/** Runtime Chemical platform adapter, installed by the Mekanism module. */
final class MekanismChemicalAdapter implements ChemicalPlatform.Adapter {

    @Override
    public boolean contains(ResourceLocation chemical) {
        return MekanismAPI.CHEMICAL_REGISTRY.getHolder(chemical)
                .filter(holder -> !holder.is(MekanismAPI.EMPTY_CHEMICAL_KEY)).isPresent();
    }

    @Override
    public boolean hasContainer(ItemStack stack) {
        return !stack.isEmpty() && Capabilities.CHEMICAL.getCapability(stack) != null;
    }

    @Override
    public ChemicalStackData sampleContainer(ItemStack stack) {
        var handler = Capabilities.CHEMICAL.getCapability(stack);
        if (handler == null) {
            return ChemicalStackData.EMPTY;
        }
        for (int tank = 0, tanks = handler.getChemicalTanks(); tank < tanks; tank++) {
            var chemical = handler.getChemicalInTank(tank);
            if (!chemical.isEmpty()) {
                return MekanismChemicalStacks.data(chemical).withAmount(1);
            }
        }
        return ChemicalStackData.EMPTY;
    }

    @Override
    public boolean interact(Player player, InteractionHand hand, ResourceHatchComponent hatch) {
        return MekanismChemicalContainers.interact(player, hand, hatch);
    }

    @Override
    public long transferAdjacent(ServerLevel level, ResourceHatchComponent hatch, BlockPos neighbor, Direction face, long cursor) {
        var peer = level.getCapability(Capabilities.CHEMICAL.block(), neighbor, face.getOpposite());
        if (peer == null || peer instanceof MekanismHatchHandler exposed && exposed.storages().contains(hatch.chemicals())) {
            return cursor;
        }
        int tanks = peer.getChemicalTanks();
        if (tanks <= 0) {
            return cursor;
        }
        int index = (int) (cursor % tanks);
        long next = (index + 1L) % tanks;
        boolean input = hatch.kind().isInput();
        var tank = hatch.chemicalTank();
        var offered = input ? peer.getChemicalInTank(index).copy() : MekanismChemicalStacks.stack(tank.getStack());
        var data = MekanismChemicalStacks.data(offered);
        long maximum = Math.min(1000L, input ? tank.simulateFill(data) : data.amount());
        if (maximum <= 0 || hatch.owner().isRemoved() || !HatchAutoTransfer.enabled(hatch, face)) {
            return next;
        }
        try (var lease = hatch.chemicals().acquire(hatch.resourceRevision(), 0)) {
            if (input) {
                var extracted = peer.extractChemical(index, maximum, Action.EXECUTE);
                if (!extracted.isEmpty() && (extracted.getAmount() > maximum || !ChemicalStack.isSameChemical(offered, extracted) || !lease.fillExact(MekanismChemicalStacks.data(extracted)))) {
                    throw new IllegalStateException("Invalid adjacent Chemical extraction");
                }
            } else {
                var remainder = peer.insertChemical(index, offered.copyWithAmount(maximum), Action.EXECUTE);
                long moved = maximum - remainder.getAmount();
                if (moved < 0 || moved > maximum || !remainder.isEmpty() && !ChemicalStack.isSameChemical(offered, remainder) || moved > 0 && !lease.drainExact(data.withAmount(moved))) {
                    throw new IllegalStateException("Invalid adjacent Chemical insertion");
                }
            }
            lease.resolve(true);
            lease.publish();
        }
        return next;
    }
}
