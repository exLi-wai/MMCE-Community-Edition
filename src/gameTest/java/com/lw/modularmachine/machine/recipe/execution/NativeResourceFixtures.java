package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

final class NativeResourceFixtures {

    private NativeResourceFixtures() {}

    static void removeBlocks(ServerLevel level, Iterable<BlockPos> placed) {
        for (var position : placed) {
            if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch && hatch.resources().kind().resource() == ResourceType.ITEM) {
                var inventory = hatch.resources().inventory();
                for (int slot = 0; slot < inventory.getSlots(); slot++) {
                    inventory.setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
            level.removeBlock(position, false);
        }
    }
}
