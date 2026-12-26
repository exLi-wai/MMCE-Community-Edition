package com.lw.modularmachine.api.hatch;

import com.lw.modularmachine.api.component.ResourceType;

import net.minecraft.resources.ResourceLocation;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Immutable complete declaration for one external ordinary combination hatch. */
public record ExternalHatchSpec(
                                ResourceLocation id,
                                List<HatchChannelDeclaration> channels,
                                @Nullable ResourceLocation uiTemplate) {

    public static final int MAX_CHANNEL_ID_LENGTH = 64;
    public static final int MAX_MODULES = 64;
    public static final int MAX_SLOT_SEGMENTS = 128;
    public static final int MAX_CONTAINER_SLOTS = Short.MAX_VALUE;

    /** Starts an immutable hatch declaration for the add-on's registered block ID. */
    public static Builder builder(ResourceLocation id) {
        return new Builder(id);
    }

    public ExternalHatchSpec(ResourceLocation id, List<HatchChannelDeclaration> channels) {
        this(id, channels, null);
    }

    public ExternalHatchSpec {
        Objects.requireNonNull(id, "id");
        if (id.getNamespace().isBlank() || id.getPath().isBlank()) {
            throw new IllegalArgumentException("External port ID must have a namespace and path");
        }
        if (uiTemplate != null && (uiTemplate.getNamespace().isBlank() || uiTemplate.getPath().isBlank())) {
            throw new IllegalArgumentException("External port " + id + " UI template ID must have a namespace and path");
        }
        channels = List.copyOf(Objects.requireNonNull(channels, "channels"));
        if (channels.isEmpty()) {
            throw new IllegalArgumentException("External port " + id + " requires at least one channel");
        }

        var ids = new HashSet<String>();
        int modules = 0;
        int itemChannels = 0;
        long itemSlots = 0;
        for (var channel : channels) {
            if (!ids.add(channel.id())) {
                throw new IllegalArgumentException("External port " + id + " has duplicate channel ID '" + channel.id() + "'");
            }
            if (!channel.id().matches("[a-z][a-z0-9_]*")) {
                throw new IllegalArgumentException("Invalid channel ID '" + channel.id() + "' in external port " + id);
            }
            if (channel.id().length() > MAX_CHANNEL_ID_LENGTH) {
                throw new IllegalArgumentException(
                        "Channel ID '" + channel.id() + "' exceeds the 64-character HatchItemSlots limit in " + id);
            }
            if (channel.resource() != ResourceType.ITEM) {
                requireModuleName(id, "gauge_", channel.id());
                modules++;
            }
            if (channel.resource() != ResourceType.ENERGY) {
                requireModuleName(id, "io_", channel.id());
                modules++;
                if (channel.direction() == HatchDirection.INPUT) {
                    requireModuleName(id, "group_", channel.id());
                    modules++;
                }
            }
            if (channel.resource() == ResourceType.ITEM) {
                itemChannels++;
                itemSlots += channel.capacity();
            }
        }

        int slotSegments = itemChannels + 2;
        if (slotSegments > MAX_SLOT_SEGMENTS) {
            throw new IllegalArgumentException(
                    "External port " + id + " derives " + slotSegments + " SlotPlan segments, maximum is 128");
        }
        if (modules > MAX_MODULES) {
            throw new IllegalArgumentException("External port " + id + " derives " + modules + " modules, maximum is 64");
        }
        if (itemSlots + 36 > MAX_CONTAINER_SLOTS) {
            throw new IllegalArgumentException(
                    "External port " + id + " has " + itemSlots + " item slots plus 36 player slots, exceeding " + Short.MAX_VALUE);
        }
    }

    private static void requireModuleName(ResourceLocation hatchId, String prefix, String channelId) {
        if (prefix.length() + channelId.length() > 64) {
            throw new IllegalArgumentException(
                    "Channel ID '" + channelId + "' makes module instance '" + prefix + channelId + "' exceed the 64-character limit in " + hatchId);
        }
    }

    /** Fluent declaration helper. {@link #build()} takes an immutable snapshot. */
    public static final class Builder {

        private final ResourceLocation id;
        private final List<HatchChannelDeclaration> channels = new ArrayList<>();
        private @Nullable ResourceLocation uiTemplate;

        private Builder(ResourceLocation id) {
            this.id = Objects.requireNonNull(id, "id");
        }

        public Builder channel(HatchChannelDeclaration channel) {
            channels.add(Objects.requireNonNull(channel, "channel"));

            return this;
        }

        /** Sets the shared fallback for UI layers without a block-specific override, or clears it with null. */
        public Builder uiTemplate(@Nullable ResourceLocation uiTemplate) {
            this.uiTemplate = uiTemplate;

            return this;
        }

        public ExternalHatchSpec build() {
            return new ExternalHatchSpec(id, channels, uiTemplate);
        }
    }
}
