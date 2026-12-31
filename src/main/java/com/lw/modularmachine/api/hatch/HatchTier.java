package com.lw.modularmachine.api.hatch;

import com.lw.modularmachine.api.component.ResourceType;

import java.util.List;
import java.util.Map;

/**
 * Initial defaults follow the old ItemBusSize, FluidHatchSize and
 * EnergyHatchData.
 */
public record HatchTier(String name, long capacity, long transferLimit) {

    public HatchTier {
        if (!validName(name) || capacity <= 0 || transferLimit < 0) {
            throw new IllegalArgumentException("Invalid hatch tier");
        }
    }

    static boolean validName(String name) {
        return name != null && name.matches("[a-z_]+");
    }

    /** Only ordinary single-channel gauges send their tier in resource status. */
    public static boolean validStatusName(String name) {
        return name != null && name.length() <= 32 && validName(name);
    }

    public static final List<HatchTier> ITEMS = List.of(
            new HatchTier("tiny", 1, 0),
            new HatchTier("small", 4, 0),
            new HatchTier("normal", 6, 0),
            new HatchTier("reinforced", 9, 0),
            new HatchTier("big", 12, 0),
            new HatchTier("huge", 16, 0),
            new HatchTier("ludicrous", 32, 0));

    public static final List<HatchTier> FLUIDS = List.of(
            new HatchTier("tiny", 100, 0),
            new HatchTier("small", 400, 0),
            new HatchTier("normal", 1_000, 0),
            new HatchTier("reinforced", 2_000, 0),
            new HatchTier("big", 4_500, 0),
            new HatchTier("huge", 8_000, 0),
            new HatchTier("ludicrous", 16_000, 0),
            new HatchTier("vacuum", 32_000, 0));

    public static final List<HatchTier> ENERGY = List.of(
            new HatchTier("tiny", 2_048, 128),
            new HatchTier("small", 4_096, 512),
            new HatchTier("normal", 8_192, 512),
            new HatchTier("reinforced", 16_384, 2_048),
            new HatchTier("big", 32_768, 8_192),
            new HatchTier("huge", 131_072, 32_768),
            new HatchTier("ludicrous", 524_288, 131_072),
            new HatchTier("ultimate", 2_097_152, 131_072));

    // The built-in defaults coincide. Runtime configuration remains independent.
    public static final List<HatchTier> CHEMICALS = FLUIDS;
    public static final int MAX_ITEM_SLOTS = 1024;

    private static final Map<ResourceType, List<HatchTier>> PRESETS = Map.of(
            ResourceType.ITEM, ITEMS, ResourceType.FLUID, FLUIDS,
            ResourceType.ENERGY, ENERGY, ResourceType.CHEMICAL, CHEMICALS);

    public static void validateLimits(ResourceType resource, long capacity, long transferLimit) {
        if (resource == ResourceType.ENERGY && (capacity <= 0 || transferLimit <= 0)) {
            throw new IllegalArgumentException("Expected positive energy limits, capacity=" + capacity + ", transferLimit=" + transferLimit);
        }
        if (capacity <= 0 || transferLimit < 0) {
            throw new IllegalArgumentException("Port channel capacity must be positive and transfer limit non-negative");
        }
        if (resource == ResourceType.ITEM && (capacity > MAX_ITEM_SLOTS || transferLimit != 0)) {
            throw new IllegalArgumentException("Item channel slots must be between 1 and " + MAX_ITEM_SLOTS);
        }
        if (resource == ResourceType.FLUID && (capacity > Integer.MAX_VALUE || transferLimit != 0)) {
            throw new IllegalArgumentException("Fluid channel capacity must fit a positive integer");
        }
        if (resource == ResourceType.CHEMICAL && transferLimit != 0) {
            throw new IllegalArgumentException("Chemical channel transfer limit must be zero");
        }
        if (!PRESETS.containsKey(resource)) {
            throw new IllegalArgumentException("Unsupported external port resource: " + resource.id());
        }
    }

    public static List<HatchTier> forResource(ResourceType resource) {
        var tiers = PRESETS.get(resource);
        if (tiers == null) {
            throw new IllegalArgumentException("No native hatch tiers for resource: " + resource.id());
        }
        return tiers;
    }
}
