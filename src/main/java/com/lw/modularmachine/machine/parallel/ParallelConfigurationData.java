package com.lw.modularmachine.machine.parallel;

import com.lw.modularmachine.machine.configuration.ConfigurationCodecs;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationType;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

public record ParallelConfigurationData(int value) implements ConfigurationData {

    public static final ConfigurationType<ParallelConfigurationData> TYPE = new ConfigurationType<>(
            ResourceLocation.parse("mmcece:parallel"), ParallelConfigurationData.class,
            ConfigurationCodecs.intRange(0, Integer.MAX_VALUE).xmap(ParallelConfigurationData::new, ParallelConfigurationData::value),
            StreamCodec.of((buffer, data) -> buffer.writeInt(data.value), buffer -> new ParallelConfigurationData(buffer.readInt())));

    @Override
    public ConfigurationType<ParallelConfigurationData> type() {
        return TYPE;
    }

    public ParallelConfigurationData {
        if (value < 0) {
            throw new IllegalArgumentException("Negative parallel configuration");
        }
    }

    @Override
    public long payloadBytes() {
        return Integer.BYTES;
    }

    @Override
    public Component typeName() {
        return ConfigurationData.name("parallel");
    }

    @Override
    public void appendTooltip(List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.configuration_card.value", value).withStyle(ChatFormatting.GRAY));
    }
}
