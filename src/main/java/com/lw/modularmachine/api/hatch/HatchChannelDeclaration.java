package com.lw.modularmachine.api.hatch;

import com.lw.modularmachine.api.component.ResourceType;

import java.util.Map;
import java.util.Objects;

/** Immutable, implementation-free declaration of one ordinary hatch channel. */
public record HatchChannelDeclaration(
                                      String id,
                                      ResourceType resource,
                                      HatchDirection direction,
                                      String tier,
                                      long capacity,
                                      long transferLimit) {

    private static final Map<ResourceType, Map<String, long[]>> PRESETS = Map.of(
            ResourceType.ITEM,
            Map.of(
                    "tiny", new long[] { 1, 0 },
                    "small", new long[] { 4, 0 },
                    "normal", new long[] { 6, 0 },
                    "reinforced", new long[] { 9, 0 },
                    "big", new long[] { 12, 0 },
                    "huge", new long[] { 16, 0 },
                    "ludicrous", new long[] { 32, 0 }),
            ResourceType.FLUID,
            Map.of(
                    "tiny", new long[] { 100, 0 },
                    "small", new long[] { 400, 0 },
                    "normal", new long[] { 1_000, 0 },
                    "reinforced", new long[] { 2_000, 0 },
                    "big", new long[] { 4_500, 0 },
                    "huge", new long[] { 8_000, 0 },
                    "ludicrous", new long[] { 16_000, 0 },
                    "vacuum", new long[] { 32_000, 0 }),
            ResourceType.ENERGY,
            Map.of(
                    "tiny", new long[] { 2_048, 128 },
                    "small", new long[] { 4_096, 512 },
                    "normal", new long[] { 8_192, 512 },
                    "reinforced", new long[] { 16_384, 2_048 },
                    "big", new long[] { 32_768, 8_192 },
                    "huge", new long[] { 131_072, 32_768 },
                    "ludicrous", new long[] { 524_288, 131_072 },
                    "ultimate", new long[] { 2_097_152, 131_072 }),
            ResourceType.CHEMICAL,
            Map.of(
                    "tiny", new long[] { 100, 0 },
                    "small", new long[] { 400, 0 },
                    "normal", new long[] { 1_000, 0 },
                    "reinforced", new long[] { 2_000, 0 },
                    "big", new long[] { 4_500, 0 },
                    "huge", new long[] { 8_000, 0 },
                    "ludicrous", new long[] { 16_000, 0 },
                    "vacuum", new long[] { 32_000, 0 }));

    public HatchChannelDeclaration {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(tier, "tier");
        if (capacity <= 0 || transferLimit < 0) {
            throw new IllegalArgumentException("Port channel capacity must be positive and transfer limit non-negative");
        }
        if (resource == ResourceType.ITEM && (capacity > 1024 || transferLimit != 0)) {
            throw new IllegalArgumentException("Item channel slots must be between 1 and 1024");
        }
        if (resource == ResourceType.FLUID && (capacity > Integer.MAX_VALUE || transferLimit != 0)) {
            throw new IllegalArgumentException("Fluid channel capacity must fit a positive integer");
        }
        if (resource == ResourceType.CHEMICAL && transferLimit != 0) {
            throw new IllegalArgumentException("Chemical channel transfer limit must be zero");
        }
        if (!isSupportedResource(resource)) {
            throw new IllegalArgumentException("Unsupported external port resource: " + resource.id());
        }
        if (!tier.matches("[a-z_]+")) {
            throw new IllegalArgumentException("Invalid port tier name: " + tier);
        }
    }

    /** Creates a channel from the built-in capacity and transfer values for a tier name. */
    public static HatchChannelDeclaration preset(String id, ResourceType resource, HatchDirection direction, String tier) {
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(tier, "tier");
        var values = PRESETS.getOrDefault(resource, Map.of()).get(tier);
        if (values == null) {
            throw new IllegalArgumentException("Unknown " + resource.id() + " port tier: " + tier);
        }

        return new HatchChannelDeclaration(id, resource, direction, tier, values[0], values[1]);
    }

    /** Creates a channel with an add-on-owned tier name and explicit limits. */
    public static HatchChannelDeclaration custom(
                                                 String id,
                                                 ResourceType resource,
                                                 HatchDirection direction,
                                                 String tier,
                                                 long capacity,
                                                 long transferLimit) {
        return new HatchChannelDeclaration(id, resource, direction, tier, capacity, transferLimit);
    }

    private static boolean isSupportedResource(ResourceType resource) {
        return resource == ResourceType.ITEM || resource == ResourceType.FLUID || resource == ResourceType.ENERGY || resource == ResourceType.CHEMICAL;
    }
}
