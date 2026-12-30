package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchChannelDeclaration;
import com.lw.modularmachine.api.hatch.HatchDirection;
import com.lw.modularmachine.api.hatch.HatchFeatures;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.config.MachineConfig;

/**
 * Immutable hatch definition. Resolve configurable limits when a host or tooltip
 * needs them.
 */
public record HatchSpec(HatchKind kind, HatchTier tier, boolean network, int itemSlotLimit) implements HatchFeatures {

    private static final int NETWORK_CAPACITY = Integer.MAX_VALUE;

    public HatchSpec(HatchKind kind, HatchTier tier, boolean network) {
        this(kind, tier, network, network ? NETWORK_CAPACITY : 64);
    }

    public HatchSpec {
        int defaultLimit = network ? NETWORK_CAPACITY : 64;
        if (itemSlotLimit != defaultLimit && (network || kind.resource() != ResourceType.ITEM || itemSlotLimit < 1 || itemSlotLimit > 64)) {
            throw new IllegalArgumentException("Only ordinary item slots accept a custom limit from 1 to 64");
        }
        if (!network) {
            HatchTier.validateLimits(kind.resource(), tier.capacity(), tier.transferLimit());
        } else if (kind.resource() == ResourceType.ENERGY) {
            throw new IllegalArgumentException("Network ports require items, fluids or chemicals");
        }
    }

    /** Translate a validated add-on declaration at registration time. */
    public static HatchSpec ordinary(HatchChannelDeclaration channel) {
        boolean input = channel.direction() == HatchDirection.INPUT;
        for (var kind : HatchKind.values()) {
            if (kind.resource() == channel.resource() && kind.isInput() == input) {
                return new HatchSpec(kind, new HatchTier(channel.tier(), channel.capacity(), channel.transferLimit()), false);
            }
        }
        throw new IllegalArgumentException("Unsupported external port resource: " + channel.resource().id());
    }

    public static HatchSpec network(HatchKind kind) {
        return new HatchSpec(kind, new HatchTier("network", networkRows(kind.isInput()), 0), true);
    }

    public static int networkRows(boolean input) {
        return input ? 9 : 36;
    }

    @Override
    public ResourceType resource() {
        return kind.resource();
    }

    @Override
    public HatchDirection direction() {
        return kind.isInput() ? HatchDirection.INPUT : HatchDirection.OUTPUT;
    }

    @Override
    public long capacity() {
        return tier.capacity();
    }

    public int rows() {
        return network ? networkRows(kind.isInput()) : 1;
    }

    boolean supportsTankGroup() {
        return !network && (resource() == ResourceType.FLUID || resource() == ResourceType.CHEMICAL);
    }

    public int itemSlots() {
        if (kind.resource() != ResourceType.ITEM) {
            return 0;
        }
        return network ? rows() : MachineConfig.itemBusSlots(tier, kind);
    }

    public boolean classicItemLayout(int slots, int writable) {
        return slots == writable && slots == tier.capacity() && HatchTier.ITEMS.contains(tier);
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
