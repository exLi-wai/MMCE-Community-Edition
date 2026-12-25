package com.lw.modularmachine.menu;

import com.lw.modularmachine.menu.module.SlotPlan;

import net.minecraft.resources.ResourceLocation;

import java.util.Map;

/** Local presentation of a machine slot segment followed by the player's 27 + 9 slots. */
public interface AuxiliaryMenu {

    ResourceLocation templateId();

    SlotPlan slotPlan();

    boolean positionSlots(Map<Integer, PlayerInventorySlots.Position> visible);
}
