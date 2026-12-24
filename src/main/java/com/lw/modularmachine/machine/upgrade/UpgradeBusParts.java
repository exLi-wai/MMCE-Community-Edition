package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Compiles candidate positions once per oriented structure, without inspecting
 * live inventories.
 */
public record UpgradeBusParts(List<BlockPos> positions, Set<BlockPos> membership) {

    public UpgradeBusParts {
        positions = positions.stream().map(BlockPos::immutable).sorted(Comparator.comparingLong(BlockPos::asLong))
                .toList();
        membership = Set.copyOf(membership);
    }

    public static UpgradeBusParts compile(StructureService.Registration registration) {
        var positions = new ArrayList<BlockPos>();
        for (int index : registration.upgradeParts()) {
            if (registration.roles().permits(index, UpgradeBusBlock.class::isInstance)) {
                positions.add(registration.pattern.position(index));
            }
        }

        return new UpgradeBusParts(positions, Set.copyOf(positions));
    }
}
