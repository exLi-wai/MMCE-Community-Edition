package com.lw.modularmachine.machine.assembly;

import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Shared player eligibility and registered/blueprint machine selection. */
final class AssemblyAccess {

    private AssemblyAccess() {}

    /** Legacy assembly selects the slotted blueprint, then the dedicated parent. */
    static ResourceLocation selectedMachine(StructureService.StructureSubject owner, boolean build) {
        ResourceLocation blueprint = null;
        if (owner instanceof MachineControllerBlockEntity controller) {
            blueprint = controller.blueprintMachineId();
        } else if (owner instanceof FactoryControllerBlockEntity factory) {
            blueprint = factory.blueprintInventory().machine();
        }
        if (blueprint != null) {
            return blueprint;
        }
        var block = owner.structureLevel().getBlockState(owner.structurePosition()).getBlock();
        if (block instanceof MachineControllerBlock controller && controller.dedicated() != null) {
            return controller.dedicated().machine();
        }
        if (block instanceof FactoryControllerBlock factory && factory.dedicated() != null) {
            return factory.dedicated().machine();
        }
        return build ? null : owner.structureMachineId();
    }

    static boolean validPlayer(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getAbilities().mayBuild;
    }
}
