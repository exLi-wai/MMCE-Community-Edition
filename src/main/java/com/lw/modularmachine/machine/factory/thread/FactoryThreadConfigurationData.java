package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.configuration.ConfigurationCodecs;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationType;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset.Thread;

import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBufUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Only player intent travels. Core allowlists and quotas belong to the destination definition. */
public record FactoryThreadConfigurationData(ResourceLocation machine, FactoryThreadPreset preset) implements ConfigurationData {

    private static final int MAX_MACHINE_ID = 256;
    private static final int MIN_ROW_BYTES = 2 + 2 + Integer.BYTES + 1;
    // Bound the list by the representable packet size, independent of machine tier.
    private static final int MAX_ROWS = Integer.MAX_VALUE / MIN_ROW_BYTES;
    private static final Codec<Thread> ROW = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.validate(id -> RecipeExecutionOptions.validThreadName(id) ? DataResult.success(id) : DataResult.error(() -> "Invalid thread name"))
                    .fieldOf("id").forGetter(Thread::id),
            ResourceLocation.CODEC.validate(id -> RecipeExecutionOptions.validRecipeId(id) ? DataResult.success(id) : DataResult.error(() -> "Invalid recipe id"))
                    .optionalFieldOf("locked_recipe").forGetter(row -> Optional.ofNullable(row.lockedRecipe())),
            ConfigurationCodecs.intRange(0, 1).xmap(value -> value == 1, enabled -> enabled ? 1 : 0).fieldOf("enabled").forGetter(Thread::enabled),
            ConfigurationCodecs.intRange(FactoryThreadState.MIN_PRIORITY, FactoryThreadState.MAX_PRIORITY).fieldOf("priority").forGetter(Thread::priority),
            ConfigurationCodecs.intRange(1, Integer.MAX_VALUE).fieldOf("parallel_limit").forGetter(Thread::parallelLimit))
            .apply(instance, (id, lock, enabled, priority, limit) -> new Thread(id, lock.orElse(null), enabled, priority, limit)));
    private static final Codec<FactoryThreadConfigurationData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ResourceLocation.CODEC.validate(id -> validMachine(id) ? DataResult.success(id) : DataResult.error(() -> "Invalid machine id"))
                    .fieldOf("machine").forGetter(FactoryThreadConfigurationData::machine),
            ROW.listOf(0, MAX_ROWS).comapFlatMap(FactoryThreadConfigurationData::decodePreset, FactoryThreadPreset::threads)
                    .fieldOf("threads").forGetter(FactoryThreadConfigurationData::preset))
            .apply(instance, FactoryThreadConfigurationData::new));

    public static final ConfigurationType<FactoryThreadConfigurationData> TYPE = new ConfigurationType<>(
            ResourceLocation.parse("mmcece:factory_threads"), FactoryThreadConfigurationData.class,
            CODEC,
            StreamCodec.of(FactoryThreadConfigurationData::write, FactoryThreadConfigurationData::read));

    @Override
    public ConfigurationType<FactoryThreadConfigurationData> type() {
        return TYPE;
    }

    public FactoryThreadConfigurationData {
        if (!validMachine(machine) || preset.threads().size() > MAX_ROWS || !preset.cores().isEmpty() || preset.maximumExtraThreads() != -1) {
            throw new IllegalArgumentException("Invalid factory configuration");
        }
    }

    public static boolean validMachine(ResourceLocation id) {
        return !id.getPath().isEmpty() && id.toString().length() <= MAX_MACHINE_ID;
    }

    private static DataResult<FactoryThreadPreset> decodePreset(List<Thread> rows) {
        try {
            return DataResult.success(new FactoryThreadPreset(rows));
        } catch (IllegalArgumentException invalid) {
            return DataResult.error(invalid::getMessage);
        }
    }

    @Override
    public FactoryThreadConfigurationData syncSample() {
        return new FactoryThreadConfigurationData(machine, new FactoryThreadPreset(List.of()));
    }

    @Override
    public Component syncFailure() {
        return ConfigurationData.feedback("factory_too_large");
    }

    @Override
    public long payloadBytes() {
        long bytes = locationBytes(machine) + VarInt.getByteSize(preset.threads().size());
        for (var row : preset.threads()) {
            int name = ByteBufUtil.utf8Bytes(row.id());
            bytes += VarInt.getByteSize(name) + name + 2 + Integer.BYTES + VarInt.getByteSize(row.parallelLimit());
            if (row.lockedRecipe() != null) {
                bytes += locationBytes(row.lockedRecipe());
            }
        }
        return bytes;
    }

    private static int locationBytes(ResourceLocation id) {
        int length = id.getNamespace().length() + 1 + id.getPath().length();
        return VarInt.getByteSize(length) + length;
    }

    private static void write(FriendlyByteBuf buffer, FactoryThreadConfigurationData data) {
        buffer.writeResourceLocation(data.machine);
        buffer.writeVarInt(data.preset.threads().size());
        for (var row : data.preset.threads()) {
            buffer.writeUtf(row.id(), 64);
            buffer.writeBoolean(row.lockedRecipe() != null);
            if (row.lockedRecipe() != null) {
                buffer.writeResourceLocation(row.lockedRecipe());
            }
            buffer.writeBoolean(row.enabled());
            buffer.writeInt(row.priority());
            buffer.writeVarInt(row.parallelLimit());
        }
    }

    private static FactoryThreadConfigurationData read(FriendlyByteBuf buffer) {
        var machine = ResourceLocation.parse(buffer.readUtf(MAX_MACHINE_ID));
        int count = buffer.readVarInt();
        if (!validMachine(machine) || count < 0 || count > MAX_ROWS || count > buffer.readableBytes() / MIN_ROW_BYTES) {
            throw new IllegalArgumentException("Invalid factory header");
        }
        var rows = new ArrayList<Thread>();
        for (int index = 0; index < count; index++) {
            String id = buffer.readUtf(64);
            var lock = readFlag(buffer) ? buffer.readResourceLocation() : null;
            rows.add(new Thread(id, lock, readFlag(buffer), buffer.readInt(), buffer.readVarInt()));
        }
        return new FactoryThreadConfigurationData(machine, new FactoryThreadPreset(rows));
    }

    private static boolean readFlag(FriendlyByteBuf buffer) {
        int value = buffer.readUnsignedByte();
        if (value > 1) {
            throw new IllegalArgumentException("Invalid thread flag");
        }
        return value == 1;
    }

    @Override
    public Component typeName() {
        return ConfigurationData.name("factory");
    }

    @Override
    public void appendTooltip(List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.mmcece.configuration_card.channels", preset.threads().size()).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal(machine.toString()).withStyle(ChatFormatting.DARK_GRAY));
    }
}
