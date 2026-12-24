package com.lw.modularmachine.machine.component;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Internal identity of a physical port. Retain the host itself in live proofs
 * and weak addresses.
 */
public interface ResourcePortHost {

    ResourcePortComponent resources();

    BlockPos getBlockPos();

    Level getLevel();

    boolean isRemoved();
}
