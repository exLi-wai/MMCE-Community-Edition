package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.config.MachineConfig;

/**
 * Immutable hatch definition. Resolve configurable limits when a host or tooltip
 * needs them.
 */
public record HatchSpec(HatchKind kind, HatchTier tier, boolean network) {

    private static final int NETWORK_CAPACITY = Integer.MAX_VALUE;

    public HatchSpec {
        if (network && kind.resource() == ResourceType.ENERGY) {
            throw new IllegalArgumentException("Network ports require items, fluids or chemicals");
        }
    }

    public static HatchSpec network(HatchKind kind) {
        return new HatchSpec(kind, new HatchTier("network", networkRows(kind.isInput()), 0), true);
    }

    public static int networkRows(boolean input) {
        return input ? 9 : 36;
    }

    public int rows() {
        return network ? networkRows(kind.isInput()) : 1;
    }

    public int itemSlots() {
        if (kind.resource() != ResourceType.ITEM) {
            return 0;
        }
        return network ? rows() : MachineConfig.itemBusSlots(tier, kind);
    }

    public int itemSlotLimit() {
        return network ? NETWORK_CAPACITY : 64;
    }

    public int fluidCapacity() {
        if (kind.resource() != ResourceType.FLUID) {
            return 0;
        }
        return network ? NETWORK_CAPACITY : (int) MachineConfig.fluidHatchCapacity(tier);
    }

    public long chemicalCapacity() {
        if (kind.resource() != ResourceType.CHEMICAL) {
            return 0;
        }
        return network ? NETWORK_CAPACITY : MachineConfig.chemicalHatchCapacity(tier);
    }

    public long energyCapacity() {
        return kind.resource() == ResourceType.ENERGY ? MachineConfig.energyHatchCapacity(tier) : 0;
    }

    public long energyTransfer() {
        return kind.resource() == ResourceType.ENERGY ? MachineConfig.energyHatchTransfer(tier) : 0;
    }
}
