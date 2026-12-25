package com.lw.modularmachine.machine.component;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Optional;

/**
 * Internal identity of a physical hatch. Retain the host itself in live proofs
 * and weak addresses.
 */
public interface ResourceHatchHost {

    /** Single-channel compatibility only. Compound hosts require a channel id. */
    ResourceHatchComponent resources();

    default ResourceHatchComponent resources(String channelId) {
        return hatchChannel(channelId).orElseThrow(() -> new IllegalArgumentException("Unknown port channel " + channelId)).resources();
    }

    /**
     * Multi-channel hosts expose their components in definition order.
     * Single-resource hosts keep the original component as their only channel.
     */
    default List<HatchChannel> hatchChannels() {
        return List.of(resources());
    }

    default Optional<HatchChannel> hatchChannel(String channelId) {
        return hatchChannels().stream().filter(channel -> channel.id().equals(channelId)).findFirst();
    }

    BlockPos getBlockPos();

    Level getLevel();

    boolean isRemoved();
}
