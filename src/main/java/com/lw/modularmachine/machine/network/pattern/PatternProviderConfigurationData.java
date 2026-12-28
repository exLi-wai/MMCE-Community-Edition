package com.lw.modularmachine.machine.network.pattern;

import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationType;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

import java.util.List;

public record PatternProviderConfigurationData(PatternProviderReference reference) implements ConfigurationData {

    private static final Codec<PatternProviderConfigurationData> CODEC = PatternProviderReference.CODEC
            .validate(value -> valid(value) ? DataResult.success(value) : DataResult.error(() -> "Invalid provider address"))
            .xmap(PatternProviderConfigurationData::new, PatternProviderConfigurationData::reference);

    public static final ConfigurationType<PatternProviderConfigurationData> TYPE = new ConfigurationType<>(
            ResourceLocation.parse("mmcece:pattern_provider"), PatternProviderConfigurationData.class,
            CODEC,
            StreamCodec.of(PatternProviderConfigurationData::write, PatternProviderConfigurationData::read));

    @Override
    public ConfigurationType<PatternProviderConfigurationData> type() {
        return TYPE;
    }

    public PatternProviderConfigurationData {
        if (!valid(reference)) {
            throw new IllegalArgumentException("Invalid provider address");
        }
    }

    private static boolean valid(PatternProviderReference reference) {
        return !reference.dimension().getPath().isEmpty() && reference.dimension().toString().length() <= FriendlyByteBuf.MAX_STRING_LENGTH && BlockPos.of(reference.position().asLong()).equals(reference.position());
    }

    private static void write(FriendlyByteBuf buffer, PatternProviderConfigurationData data) {
        var target = data.reference;
        buffer.writeResourceLocation(target.dimension());
        buffer.writeBlockPos(target.position());
        buffer.writeUUID(target.provider());
    }

    private static PatternProviderConfigurationData read(FriendlyByteBuf buffer) {
        return new PatternProviderConfigurationData(new PatternProviderReference(
                buffer.readResourceLocation(), buffer.readBlockPos(), buffer.readUUID()));
    }

    @Override
    public long payloadBytes() {
        int length = reference.dimension().toString().length();
        return VarInt.getByteSize(length) + length + 3 * Long.BYTES;
    }

    @Override
    public Component typeName() {
        return ConfigurationData.name("pattern_provider");
    }

    @Override
    public void appendTooltip(List<Component> tooltip) {
        tooltip.add(Component.translatable(
                "tooltip.mmcece.configuration_card.pattern_target",
                reference.dimension().toString(),
                reference.position().toShortString()).withStyle(ChatFormatting.GRAY));
    }
}
