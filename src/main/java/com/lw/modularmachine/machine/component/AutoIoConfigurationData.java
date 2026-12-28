package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.item.tool.WrenchInteractions;
import com.lw.modularmachine.machine.configuration.ConfigurationCodecs;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationType;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.Arrays;
import java.util.List;

public record AutoIoConfigurationData(int mask) implements ConfigurationData {

    public AutoIoConfigurationData {
        if (!HatchConfigurationState.validFaces(mask)) {
            throw new IllegalArgumentException("Invalid auto IO mask");
        }
    }

    public static final ConfigurationType<AutoIoConfigurationData> TYPE = new ConfigurationType<>(
            ResourceLocation.parse("mmcece:auto_io"), AutoIoConfigurationData.class,
            ConfigurationCodecs.intRange(0, HatchConfigurationState.ALL_AUTO_IO_FACES).xmap(AutoIoConfigurationData::new, AutoIoConfigurationData::mask),
            StreamCodec.of((buffer, data) -> buffer.writeByte(data.mask), buffer -> new AutoIoConfigurationData(buffer.readUnsignedByte())));

    @Override
    public ConfigurationType<AutoIoConfigurationData> type() {
        return TYPE;
    }

    @Override
    public long payloadBytes() {
        return 1;
    }

    @Override
    public Component typeName() {
        return ConfigurationData.name("port_faces");
    }

    @Override
    public void appendTooltip(List<Component> tooltip) {
        tooltip.add(faceSummary(mask).withStyle(ChatFormatting.GRAY));
    }

    private static MutableComponent faceSummary(int mask) {
        if (mask == 0) {
            return Component.translatable("tooltip.mmcece.configuration_card.faces_off");
        }
        var enabled = Arrays.stream(Direction.values()).filter(face -> (mask & (1 << face.get3DDataValue())) != 0).toList();
        return Component.translatable(
                "tooltip.mmcece.configuration_card.faces",
                ComponentUtils.formatList(enabled, WrenchInteractions::direction));
    }
}
