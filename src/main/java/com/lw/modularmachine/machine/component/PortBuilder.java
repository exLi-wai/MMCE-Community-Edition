package com.lw.modularmachine.machine.component;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Each declaration returns a new builder. Resolve default keys only once the
 * number of channels is known, so declaration order never determines a key.
 */
public final class PortBuilder {

    private record ChannelRequest(String id, PortSpec spec, @Nullable String storageKey) {

        PortChannelSpec resolve(boolean single) {
            String key = storageKey;
            if (key == null) {
                key = single ? PortChannelSpec.SINGLE_STORAGE_KEY : PortChannelSpec.SINGLE_STORAGE_KEY + "_" + id;
            }

            return new PortChannelSpec(id, spec, key);
        }
    }

    private final String id;
    private final List<ChannelRequest> channels;

    private PortBuilder(String id, List<ChannelRequest> channels) {
        this.id = id;
        this.channels = List.copyOf(channels);
    }

    public static PortBuilder create(String id) {
        PortChannelSpec.requireIdentifier(id, "port id");

        return new PortBuilder(id, List.of());
    }

    public PortBuilder itemInput(String id, HatchTier tier) {
        return channel(id, PortKind.ITEM_INPUT, tier);
    }

    public PortBuilder itemOutput(String id, HatchTier tier) {
        return channel(id, PortKind.ITEM_OUTPUT, tier);
    }

    public PortBuilder fluidInput(String id, HatchTier tier) {
        return channel(id, PortKind.FLUID_INPUT, tier);
    }

    public PortBuilder fluidOutput(String id, HatchTier tier) {
        return channel(id, PortKind.FLUID_OUTPUT, tier);
    }

    public PortBuilder energyInput(String id, HatchTier tier) {
        return channel(id, PortKind.ENERGY_INPUT, tier);
    }

    public PortBuilder energyOutput(String id, HatchTier tier) {
        return channel(id, PortKind.ENERGY_OUTPUT, tier);
    }

    public PortBuilder chemicalInput(String id, HatchTier tier) {
        return channel(id, PortKind.CHEMICAL_INPUT, tier);
    }

    public PortBuilder chemicalOutput(String id, HatchTier tier) {
        return channel(id, PortKind.CHEMICAL_OUTPUT, tier);
    }

    public PortBuilder channel(String channelId, PortKind kind, HatchTier tier) {
        return channel(channelId, new PortSpec(kind, tier, false));
    }

    public PortBuilder channel(String channelId, PortSpec spec) {
        return append(new ChannelRequest(channelId, spec, null));
    }

    public PortBuilder channel(String channelId, PortKind kind, HatchTier tier, String storageKey) {
        return channel(channelId, new PortSpec(kind, tier, false), storageKey);
    }

    public PortBuilder channel(String channelId, PortSpec spec, String storageKey) {
        return append(new ChannelRequest(channelId, spec, Objects.requireNonNull(storageKey, "storageKey")));
    }

    public PortBuilder channel(PortChannelSpec channel) {
        return channel(channel.id(), channel.spec(), channel.storageKey());
    }

    private PortBuilder append(ChannelRequest channel) {
        var next = new ArrayList<>(channels);
        next.add(channel);

        return new PortBuilder(id, next);
    }

    public PortDefinition build() {
        boolean single = channels.size() == 1;

        return new PortDefinition(id, channels.stream().map(channel -> channel.resolve(single)).toList());
    }
}
