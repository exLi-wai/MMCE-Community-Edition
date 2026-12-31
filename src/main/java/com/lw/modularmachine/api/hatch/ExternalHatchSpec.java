package com.lw.modularmachine.api.hatch;

import net.minecraft.resources.ResourceLocation;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Immutable complete declaration for one external ordinary combination hatch. */
public record ExternalHatchSpec(
                                ResourceLocation id,
                                List<HatchChannelDeclaration> channels,
                                @Nullable ResourceLocation uiTemplate) {

    public static final int MAX_CHANNEL_ID_LENGTH = HatchFeatures.MAX_CHANNEL_ID_LENGTH;
    public static final int MAX_MODULES = HatchFeatures.MAX_MODULES;
    public static final int MAX_SLOT_SEGMENTS = HatchFeatures.MAX_SLOT_SEGMENTS;
    public static final int MAX_CONTAINER_SLOTS = HatchFeatures.MAX_CONTAINER_SLOTS;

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

        var byId = new LinkedHashMap<String, HatchChannelDeclaration>();
        for (var channel : channels) {
            if (byId.putIfAbsent(channel.id(), channel) != null) {
                throw new IllegalArgumentException("External port " + id + " has duplicate channel ID '" + channel.id() + "'");
            }
        }
        HatchFeatures.validateLayout("External port " + id, byId);
        if (channels.size() == 1) {
            var channel = channels.getFirst();
            if (channel.hasGauge() && !HatchTier.validStatusName(channel.tier())) {
                throw new IllegalArgumentException("Invalid resource status tier for external port " + id + ": " + channel.tier());
            }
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
