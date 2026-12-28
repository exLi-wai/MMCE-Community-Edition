package com.lw.modularmachine.machine.configuration;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;

import java.util.Objects;

/** Internal wire identity. The class token checks the value before typed encoding. */
public record ConfigurationType<T extends ConfigurationData>(
                                                             ResourceLocation id,
                                                             Class<T> valueClass,
                                                             Codec<T> codec,
                                                             StreamCodec<FriendlyByteBuf, T> streamCodec) {

    public ConfigurationType {
        if (id.getPath().isEmpty() || id.toString().length() > FriendlyByteBuf.MAX_STRING_LENGTH) {
            throw new IllegalArgumentException("Invalid configuration id");
        }
        Objects.requireNonNull(valueClass);
        Objects.requireNonNull(codec);
        Objects.requireNonNull(streamCodec);
    }

    void encode(FriendlyByteBuf buffer, ConfigurationData data) {
        streamCodec.encode(buffer, valueClass.cast(data));
    }
}
