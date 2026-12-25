package com.lw.modularmachine.machine.component;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Optional;

/**
 * Internal identity of a physical port. Retain the host itself in live proofs
 * and weak addresses.
 */
public interface ResourcePortHost {

    /** Single-channel compatibility only. Compound hosts require a channel id. */
    ResourcePortComponent resources();

    default ResourcePortComponent resources(String channelId) {
        return portChannel(channelId).orElseThrow(() -> new IllegalArgumentException("Unknown port channel " + channelId)).resources();
    }

    /**
     * Multi-channel hosts expose their components in definition order.
     * Single-resource hosts keep the original component as their only channel.
     */
    default List<PortChannel> portChannels() {
        return List.of(resources());
    }

    default Optional<PortChannel> portChannel(String channelId) {
        return portChannels().stream().filter(channel -> channel.id().equals(channelId)).findFirst();
    }

    BlockPos getBlockPos();

    Level getLevel();

    boolean isRemoved();
}
