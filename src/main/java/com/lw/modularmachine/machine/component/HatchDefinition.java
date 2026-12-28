package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.hatch.HatchFeatures;
import com.lw.modularmachine.api.hatch.HatchTier;

import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/**
 * Immutable declaration of a hatch and its resource channels.
 */
public record HatchDefinition(String id, List<HatchChannelSpec> channels, @Nullable ResourceLocation uiTemplate) {

    public HatchDefinition(String id, List<HatchChannelSpec> channels) {
        this(id, channels, null);
    }

    public HatchDefinition {
        HatchChannelSpec.requireIdentifier(id, "port id");
        channels = List.copyOf(channels);
        if (channels.isEmpty()) {
            throw new IllegalArgumentException("Port definition requires a channel");
        }
        var byId = new LinkedHashMap<String, HatchSpec>();
        var storageKeys = new HashSet<String>();
        for (var channel : channels) {
            if (byId.putIfAbsent(channel.id(), channel.spec()) != null) {
                throw new IllegalArgumentException("Duplicate port channel id: " + channel.id());
            }
            if (!storageKeys.add(channel.storageKey())) {
                throw new IllegalArgumentException("Duplicate port storage key: " + channel.storageKey());
            }
            if (channels.size() > 1 && channel.spec().network()) {
                throw new IllegalArgumentException("Network ports require a single channel");
            }
        }
        HatchFeatures.validateLayout(id, byId);
    }

    public static HatchDefinition single(String id, HatchSpec spec) {
        return new HatchDefinition(id, List.of(HatchChannelSpec.single(spec)), null);
    }

    public static HatchDefinition single(String id, HatchKind kind, HatchTier tier, ResourceLocation uiTemplate) {
        return new HatchDefinition(id, List.of(HatchChannelSpec.single(new HatchSpec(kind, tier, false))), uiTemplate);
    }

    public static HatchDefinition single(String id, HatchKind kind, HatchTier tier) {
        return single(id, new HatchSpec(kind, tier, false));
    }

    public Optional<HatchChannelSpec> channel(String channelId) {
        return channels.stream().filter(channel -> channel.id().equals(channelId)).findFirst();
    }

    public HatchChannelSpec singleChannel() {
        if (!hasSingleChannel()) {
            throw new IllegalStateException("Port definition has multiple channels");
        }

        return channels.getFirst();
    }

    public boolean supportsInputGroup() {
        return channels.stream().anyMatch(channel -> channel.spec().supportsInputGroup());
    }

    public boolean hasSingleChannel() {
        return channels.size() == 1;
    }
}
