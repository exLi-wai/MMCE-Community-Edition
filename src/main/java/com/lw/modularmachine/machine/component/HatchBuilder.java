package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.hatch.HatchTier;

import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Each declaration returns a new builder. Resolve default keys only once the
 * number of channels is known, so declaration order never determines a key.
 */
public final class HatchBuilder {

    private record ChannelRequest(String id, HatchSpec spec, @Nullable String storageKey) {

        HatchChannelSpec resolve(boolean single) {
            String key = storageKey;
            if (key == null) {
                key = single ? HatchChannelSpec.SINGLE_STORAGE_KEY : HatchChannelSpec.SINGLE_STORAGE_KEY + "_" + id;
            }

            return new HatchChannelSpec(id, spec, key);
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

    public HatchBuilder itemInput(String id, HatchTier tier) {
        return channel(id, HatchKind.ITEM_INPUT, tier);
    }

    public HatchBuilder itemOutput(String id, HatchTier tier) {
        return channel(id, HatchKind.ITEM_OUTPUT, tier);
    }

    public HatchBuilder fluidInput(String id, HatchTier tier) {
        return channel(id, HatchKind.FLUID_INPUT, tier);
    }

    public HatchBuilder fluidOutput(String id, HatchTier tier) {
        return channel(id, HatchKind.FLUID_OUTPUT, tier);
    }

    public HatchBuilder energyInput(String id, HatchTier tier) {
        return channel(id, HatchKind.ENERGY_INPUT, tier);
    }

    public HatchBuilder energyOutput(String id, HatchTier tier) {
        return channel(id, HatchKind.ENERGY_OUTPUT, tier);
    }

    public HatchBuilder chemicalInput(String id, HatchTier tier) {
        return channel(id, HatchKind.CHEMICAL_INPUT, tier);
    }

    public HatchBuilder chemicalOutput(String id, HatchTier tier) {
        return channel(id, HatchKind.CHEMICAL_OUTPUT, tier);
    }

    public HatchBuilder channel(String channelId, HatchKind kind, HatchTier tier) {
        return channel(channelId, new HatchSpec(kind, tier, false));
    }

    public HatchBuilder channel(String channelId, HatchSpec spec) {
        return append(new ChannelRequest(channelId, spec, null));
    }

    public HatchBuilder channel(String channelId, HatchKind kind, HatchTier tier, String storageKey) {
        return channel(channelId, new HatchSpec(kind, tier, false), storageKey);
    }

    public HatchBuilder channel(String channelId, HatchSpec spec, String storageKey) {
        return append(new ChannelRequest(channelId, spec, Objects.requireNonNull(storageKey, "storageKey")));
    }

    public HatchBuilder channel(HatchChannelSpec channel) {
        return channel(channel.id(), channel.spec(), channel.storageKey());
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
