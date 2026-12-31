package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.hatch.HatchFeatures;
import com.lw.modularmachine.api.hatch.HatchTier;

import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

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
        var byId = new LinkedHashMap<String, HatchChannelSpec>();
        var storageKeys = new HashSet<String>();
        for (var channel : channels) {
            if (byId.putIfAbsent(channel.id(), channel) != null) {
                throw new IllegalArgumentException("Duplicate port channel id: " + channel.id());
            }
            if (!storageKeys.add(channel.storageKey())) {
                throw new IllegalArgumentException("Duplicate port storage key: " + channel.storageKey());
            }
            if (channels.size() > 1 && channel.network()) {
                throw new IllegalArgumentException("Network ports require a single channel");
            }
        }
        for (var channel : channels) {
            if (channel.isGroupHead()) {
                continue;
            }
            var head = byId.get(channel.displayGroupId());
            if (head == null || !head.isGroupHead() || !channel.spec().supportsTankGroup() || !channel.spec().equals(head.spec())) {
                throw new IllegalArgumentException("Invalid gauge group: " + channel.displayGroupId());
            }
        }
        HatchFeatures.validateLayout(id, byId);
        if (channels.size() == 1) {
            var channel = channels.getFirst();
            var tier = channel.spec().tier().name();
            if (!channel.network() && channel.hasGauge() && !HatchTier.validStatusName(tier)) {
                throw new IllegalArgumentException("Invalid resource status tier for port " + id + ": " + tier);
            }
        }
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

    /** Group only explicit multi-slot declarations, keeping physical order within each grid. */
    public Map<String, List<HatchChannelSpec>> displayGroups() {
        return Collections.unmodifiableMap(channels.stream().collect(
                Collectors.groupingBy(HatchChannelSpec::displayGroupId, LinkedHashMap::new, Collectors.toUnmodifiableList())));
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
        return channels.stream().anyMatch(HatchChannelSpec::supportsInputGroup);
    }

    public boolean hasSingleChannel() {
        return channels.size() == 1;
    }
}
