package com.lw.modularmachine.machine.upgrade.definition;

import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.Set;

/**
 * Immutable legacy-compatible allow/deny rules evaluated before stack scaling.
 */
public record UpgradeCompatibility(
                                   Set<ResourceLocation> compatibleMachines,
                                   Set<ResourceLocation> incompatibleMachines) {

    public UpgradeCompatibility {
        compatibleMachines = Set.copyOf(compatibleMachines);
        incompatibleMachines = Set.copyOf(incompatibleMachines);
        if (!Collections.disjoint(compatibleMachines, incompatibleMachines)) {
            throw new IllegalArgumentException("Upgrade machine lists overlap");
        }
    }

    public static UpgradeCompatibility unrestricted() {
        return new UpgradeCompatibility(Set.of(), Set.of());
    }

    public boolean allows(ResourceLocation machine) {
        if (machine == null) {
            return compatibleMachines.isEmpty() && incompatibleMachines.isEmpty();
        }

        return (compatibleMachines.isEmpty() || compatibleMachines.contains(machine)) && !incompatibleMachines.contains(machine);
    }
}
