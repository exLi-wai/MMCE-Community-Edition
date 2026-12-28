package com.lw.modularmachine.machine.network.pattern;

import com.lw.modularmachine.machine.configuration.ConfigurationCodecs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal stable same-dimension address carried by configuration cards and
 * mirrors.
 */
public record PatternProviderReference(ResourceLocation dimension, BlockPos position, UUID provider) {

    // Keep vanilla int-array encoding, but check each number before INT_STREAM can narrow it.
    private static final Codec<BlockPos> POSITION = Codec.of(BlockPos.CODEC, ConfigurationCodecs.INTEGER.listOf(3, 3)
            .map(values -> new BlockPos(values.get(0), values.get(1), values.get(2))));
    private static final Codec<UUID> PROVIDER = Codec.of(UUIDUtil.CODEC, ConfigurationCodecs.INTEGER.listOf(4, 4)
            .map(values -> UUIDUtil.uuidFromIntArray(values.stream().mapToInt(Integer::intValue).toArray())));

    public static final Codec<PatternProviderReference> CODEC = RecordCodecBuilder.create(
            instance -> instance
                    .group(
                            ResourceLocation.CODEC.fieldOf("dimension").forGetter(PatternProviderReference::dimension),
                            POSITION.fieldOf("position").forGetter(PatternProviderReference::position),
                            PROVIDER.fieldOf("provider").forGetter(PatternProviderReference::provider))
                    .apply(instance, PatternProviderReference::new));

    public PatternProviderReference {
        Objects.requireNonNull(dimension);
        position = Objects.requireNonNull(position).immutable();
        Objects.requireNonNull(provider);
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString("dimension", dimension.toString());
        tag.putLong("position", position.asLong());
        tag.putUUID("provider", provider);
        return tag;
    }

    public static PatternProviderReference load(CompoundTag tag) {
        if (!tag.contains("dimension", Tag.TAG_STRING) || !tag.contains("position", Tag.TAG_LONG) || !tag.hasUUID("provider")) {
            throw new IllegalArgumentException("Incomplete pattern provider reference");
        }
        return new PatternProviderReference(
                ResourceLocation.parse(tag.getString("dimension")),
                BlockPos.of(tag.getLong("position")),
                tag.getUUID("provider"));
    }
}
