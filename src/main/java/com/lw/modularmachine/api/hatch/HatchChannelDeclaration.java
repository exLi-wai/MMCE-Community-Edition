package com.lw.modularmachine.api.hatch;

import com.lw.modularmachine.api.component.ResourceType;

import java.util.Objects;

/** Immutable declaration of one ordinary hatch channel. */
public record HatchChannelDeclaration(
                                      String id,
                                      ResourceType resource,
                                      HatchDirection direction,
                                      String tier,
                                      long capacity,
                                      long transferLimit)
        implements HatchFeatures {

    public HatchChannelDeclaration {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(tier, "tier");
        HatchTier.validateLimits(resource, capacity, transferLimit);
        if (!HatchTier.validName(tier)) {
            throw new IllegalArgumentException("Invalid port tier name: " + tier);
        }
    }

    /** Creates a channel from the built-in capacity and transfer values for a tier name. */
    public static HatchChannelDeclaration preset(String id, ResourceType resource, HatchDirection direction, String tier) {
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(tier, "tier");
        for (var preset : HatchTier.forResource(resource)) {
            if (preset.name().equals(tier)) {
                return new HatchChannelDeclaration(id, resource, direction, tier, preset.capacity(), preset.transferLimit());
            }
        }
        throw new IllegalArgumentException("Unknown " + resource.id() + " port tier: " + tier);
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

    @Override
    public boolean network() {
        return false;
    }
}
