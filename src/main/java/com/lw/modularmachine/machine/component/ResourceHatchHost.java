package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Optional;

/**
 * Internal identity of a physical hatch. Retain the host itself in live proofs
 * and weak addresses.
 */
public interface ResourceHatchHost {

    /** Only ordinary ports opt into external capability views. Network buffers stay private. */
    interface Ordinary extends ResourceHatchHost {

        default List<ResourceHatchComponent> supported(ResourceType type) {
            var channels = hatchChannels();
            if (channels.size() == 1) {
                var only = channels.getFirst().resources();
                return supports(only, type) ? List.of(only) : List.of();
            }
            return channels.stream().map(HatchChannel::resources).filter(channel -> supports(channel, type)).toList();
        }

        private boolean supports(ResourceHatchComponent channel, ResourceType type) {
            return channel.host() == this && channel.kind().resource() == type && !channel.spec().network() && channel.schemaSupported();
        }
    }

    /** One input group for the physical block, independent of channel ordering. */
    HatchInputGroup inputGroup();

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
