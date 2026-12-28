package com.lw.modularmachine.machine.assembly;

import com.lw.modularmachine.block.mmcece.controller.ControllerBlock;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/** Shared player eligibility and registered/blueprint machine selection. */
final class AssemblyAccess {

    private AssemblyAccess() {}

    /** Only a query can fall back to the machine discovered from the structure. */
    static ResourceLocation selectedMachine(StructureService.StructureSubject owner, boolean build) {
        var blueprint = owner instanceof ControllerServices.Host host ? host.blueprintMachineId() : null;
        if (blueprint != null) {
            return blueprint;
        }
        var block = owner.structureLevel().getBlockState(owner.structurePosition()).getBlock();
        if (block instanceof ControllerBlock<?> controller && controller.dedicated() != null) {
            return controller.dedicated().machine();
        }

        return build ? null : owner.structureMachineId();
    }

    static boolean validPlayer(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getAbilities().mayBuild;
    }
}
