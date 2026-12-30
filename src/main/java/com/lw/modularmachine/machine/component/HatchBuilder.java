package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.hatch.HatchFeatures;
import com.lw.modularmachine.api.hatch.HatchTier;

import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Each declaration returns a new builder. Resolve default keys only once the
 * number of channels is known. Use explicit IDs to pin repeated channels across reordering.
 */
public final class HatchBuilder implements HatchChannelBuilder<HatchBuilder> {

    private record ChannelRequest(String id, HatchSpec spec, @Nullable String storageKey, String displayGroupId) {

        HatchChannelSpec resolve(boolean single) {
            String key = storageKey;
            if (key == null) {
                key = single ? HatchChannelSpec.SINGLE_STORAGE_KEY : HatchChannelSpec.SINGLE_STORAGE_KEY + "_" + id;
            }

            return new HatchChannelSpec(id, spec, key, displayGroupId);
        }
    }

    private final String id;
    private final List<ChannelRequest> channels;
    private final @Nullable ResourceLocation uiTemplate;

    private HatchBuilder(String id, List<ChannelRequest> channels, @Nullable ResourceLocation uiTemplate) {
        this.id = id;
        this.channels = List.copyOf(channels);
        this.uiTemplate = uiTemplate;
    }

    public static HatchBuilder create(String id) {
        HatchChannelSpec.requireIdentifier(id, "port id");

        return new HatchBuilder(id, List.of(), null);
    }

    @Override
    public String nextChannelId(HatchKind kind, int slots) {
        String base = switch (kind) {
            case ITEM_INPUT, ITEM_OUTPUT -> "items";
            case FLUID_INPUT, FLUID_OUTPUT -> "fluid";
            case CHEMICAL_INPUT, CHEMICAL_OUTPUT -> "chemical";
            case ENERGY_INPUT, ENERGY_OUTPUT -> "energy";
        };
        if (!kind.isInput()) {
            base += "_output";
        }
        validateSlotCount(base, slots);
        var used = new HashSet<String>();
        for (var channel : channels) {
            used.add(channel.id());
        }
        String candidate = base;
        for (int index = 2; overlaps(used, candidate, slots); index++) {
            candidate = slotId(base, index);
        }
        return candidate;
    }

    private static boolean overlaps(Set<String> used, String id, int slots) {
        for (int index = 1; index <= slots; index++) {
            if (used.contains(slotId(id, index))) {
                return true;
            }
        }
        return false;
    }

    private static String slotId(String id, int index) {
        return index == 1 ? id : id + "_" + index;
    }

    private static void validateSlotCount(String id, int slots) {
        if (slots < 1 || slots > HatchFeatures.MAX_MODULES) {
            throw new IllegalArgumentException("Invalid ordinary gauge slot count for " + id + ": " + slots);
        }
    }

    @Override
    public HatchBuilder gaugeSlots(String id, HatchSpec spec, int slots) {
        validateSlotCount(id, slots);
        if (!spec.hasGauge() || spec.network()) {
            throw new IllegalArgumentException("Expected an ordinary gauge for " + id);
        }
        if (slots > 1 && !spec.supportsTankGroup()) {
            throw new IllegalArgumentException("Only fluid and chemical declarations support multiple tanks: " + id);
        }
        var next = new ArrayList<>(channels);
        for (int index = 1; index <= slots; index++) {
            next.add(new ChannelRequest(slotId(id, index), spec, null, id));
        }
        return new HatchBuilder(this.id, next, uiTemplate);
    }

    public HatchBuilder channel(String channelId, HatchKind kind, HatchTier tier) {
        return channel(channelId, new HatchSpec(kind, tier, false));
    }

    @Override
    public HatchBuilder channel(String channelId, HatchSpec spec) {
        return append(new ChannelRequest(channelId, spec, null, channelId));
    }

    public HatchBuilder channel(String channelId, HatchKind kind, HatchTier tier, String storageKey) {
        return channel(channelId, new HatchSpec(kind, tier, false), storageKey);
    }

    public HatchBuilder channel(String channelId, HatchSpec spec, String storageKey) {
        return append(new ChannelRequest(channelId, spec, Objects.requireNonNull(storageKey, "storageKey"), channelId));
    }

    public HatchBuilder channel(HatchChannelSpec channel) {
        return append(new ChannelRequest(channel.id(), channel.spec(), channel.storageKey(), channel.displayGroupId()));
    }

    public HatchBuilder uiTemplate(@Nullable ResourceLocation uiTemplate) {
        return new HatchBuilder(id, channels, uiTemplate);
    }

    private HatchBuilder append(ChannelRequest channel) {
        var next = new ArrayList<>(channels);
        next.add(channel);

        return new HatchBuilder(id, next, uiTemplate);
    }

    public HatchDefinition build() {
        boolean single = channels.size() == 1;

        return new HatchDefinition(id, channels.stream().map(channel -> channel.resolve(single)).toList(), uiTemplate);
    }
}
