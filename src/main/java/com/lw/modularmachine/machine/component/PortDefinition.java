package com.lw.modularmachine.machine.component;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/**
 * Immutable declaration of a port and its resource channels.
 */
public record PortDefinition(String id, List<PortChannelSpec> channels) {

    public PortDefinition {
        PortChannelSpec.requireIdentifier(id, "port id");
        channels = List.copyOf(channels);
        if (channels.isEmpty()) {
            throw new IllegalArgumentException("Port definition requires a channel");
        }
        var ids = new HashSet<String>();
        var storageKeys = new HashSet<String>();
        for (var channel : channels) {
            if (!ids.add(channel.id())) {
                throw new IllegalArgumentException("Duplicate port channel id: " + channel.id());
            }
            if (!storageKeys.add(channel.storageKey())) {
                throw new IllegalArgumentException("Duplicate port storage key: " + channel.storageKey());
            }
            if (channels.size() > 1 && channel.spec().network()) {
                throw new IllegalArgumentException("Network ports require a single channel");
            }
        }
    }

    public static PortDefinition single(String id, PortSpec spec) {
        return new PortDefinition(id, List.of(PortChannelSpec.single(spec)));
    }

    public static PortDefinition single(String id, PortKind kind, HatchTier tier) {
        return single(id, new PortSpec(kind, tier, false));
    }

    public Optional<PortChannelSpec> channel(String channelId) {
        return channels.stream().filter(channel -> channel.id().equals(channelId)).findFirst();
    }

    public PortChannelSpec singleChannel() {
        if (!hasSingleChannel()) {
            throw new IllegalStateException("Port definition has multiple channels");
        }

        return channels.getFirst();
    }

    public boolean hasSingleChannel() {
        return channels.size() == 1;
    }
}
