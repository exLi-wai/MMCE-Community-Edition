package com.lw.modularmachine.machine.appearance;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.block.StatedMachineComponentBlock;
import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;

import java.util.Map;

/** Internal, explicit model-hiding scope; unrelated to resource selectors. */
public enum MachineComponentType implements StringRepresentable {

    CONTROLLER("controller"),
    CASING("casing"),
    ITEM_BUS("item_bus"),
    FLUID_HATCH("fluid_hatch"),
    ENERGY_HATCH("energy_hatch"),
    PARALLEL_CONTROLLER("parallel_controller"),
    UPGRADE_BUS("upgrade_bus"),
    CHEMICAL_HATCH("chemical_hatch");

    private final String name;
    private static final Map<ResourceType, MachineComponentType> RESOURCE_MODELS = Map.of(
            ResourceType.ITEM,
            ITEM_BUS,
            ResourceType.FLUID,
            FLUID_HATCH,
            ResourceType.ENERGY,
            ENERGY_HATCH,
            ResourceType.CHEMICAL,
            CHEMICAL_HATCH);

    MachineComponentType(String name) {
        this.name = name;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    /**
     * Registered casing models with a tint, excluding the separate Stated variants.
     */
    public static boolean isCasing(Block block) {
        return block instanceof MMBaseBlock<?> && MachineRegistries.CASING_MODELS.containsKey(block);
    }

    public static MachineComponentType forBlock(Block block) {
        if (block instanceof MachineControllerBlock || block instanceof FactoryControllerBlock) {
            return CONTROLLER;
        }
        if (isCasing(block) || block instanceof StatedMachineComponentBlock) {
            return CASING;
        }
        if (block instanceof HatchBlock hatch && hatch.hatchDefinition().hasSingleChannel()) {
            return RESOURCE_MODELS.get(hatch.kind().resource());
        }
        if (block instanceof ParallelControllerBlock) {
            return PARALLEL_CONTROLLER;
        }
        if (block instanceof UpgradeBusBlock) {
            return UPGRADE_BUS;
        }

        return null;
    }
}
