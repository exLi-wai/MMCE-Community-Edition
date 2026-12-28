package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.machine.configuration.ConfigurationCodecs;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationType;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;

import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Objects;

public record InputGroupConfigurationData(Family family, int number) implements ConfigurationData {

    public enum Family implements StringRepresentable {

        ITEM_GROUP("item_group"),
        FLUID_GROUP("fluid_group");

        private final String key;

        Family(String key) {
            this.key = key;
        }

        @Override
        public String getSerializedName() {
            return key;
        }
    }

    private static final Codec<Family> FAMILY = StringRepresentable.fromEnum(Family::values);
    private static final Codec<InputGroupConfigurationData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            FAMILY.fieldOf("family").forGetter(InputGroupConfigurationData::family),
            ConfigurationCodecs.INTEGER.validate(value -> value == InputGroup.SHARED || value > 0 ? DataResult.success(value) : DataResult.error(() -> "Invalid group"))
                    .fieldOf("number").forGetter(InputGroupConfigurationData::number))
            .apply(instance, InputGroupConfigurationData::new));

    public InputGroupConfigurationData {
        Objects.requireNonNull(family);
        InputGroup.require(number);
    }

    public static final ConfigurationType<InputGroupConfigurationData> TYPE = new ConfigurationType<>(
            ResourceLocation.parse("mmcece:input_group"), InputGroupConfigurationData.class,
            CODEC,
            StreamCodec.of(InputGroupConfigurationData::write, InputGroupConfigurationData::read));

    @Override
    public ConfigurationType<InputGroupConfigurationData> type() {
        return TYPE;
    }

    private static void write(FriendlyByteBuf buffer, InputGroupConfigurationData data) {
        buffer.writeByte(data.family == Family.ITEM_GROUP ? 1 : 2);
        buffer.writeInt(data.number);
    }

    private static InputGroupConfigurationData read(FriendlyByteBuf buffer) {
        var family = switch (buffer.readUnsignedByte()) {
            case 1 -> Family.ITEM_GROUP;
            case 2 -> Family.FLUID_GROUP;
            default -> throw new IllegalArgumentException("Invalid input group family");
        };
        return new InputGroupConfigurationData(family, buffer.readInt());
    }

    @Override
    public long payloadBytes() {
        return 1 + Integer.BYTES;
    }

    @Override
    public Component typeName() {
        return ConfigurationData.name(family.key);
    }

    @Override
    public void appendTooltip(List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.configuration_card.group", number).withStyle(ChatFormatting.GRAY));
    }
}
