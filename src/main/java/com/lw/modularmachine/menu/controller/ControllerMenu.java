package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.menu.PositionedSlotMenu;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Stable block identity and local presentation only. Neither is part of the opening data. */
public interface ControllerMenu extends PositionedSlotMenu {

    ResourceLocation templateId();

    static ResourceLocation blockId(BlockEntity entity) {
        return BuiltInRegistries.BLOCK.getKey(entity.getBlockState().getBlock());
    }
}
