package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.menu.PlayerInventorySlots.Position;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Map;

/** Stable block identity and local presentation only. Neither is part of the opening data. */
public interface ControllerMenu {

    ResourceLocation templateId();

    boolean positionSlots(Map<Integer, Position> visible);

    static ResourceLocation blockId(BlockEntity entity) {
        return BuiltInRegistries.BLOCK.getKey(entity.getBlockState().getBlock());
    }
}
