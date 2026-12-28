package com.lw.modularmachine.machine.configuration;

import com.lw.modularmachine.machine.component.AutoIoConfigurationData;
import com.lw.modularmachine.machine.component.InputGroupConfigurationData;
import com.lw.modularmachine.machine.component.InputGroupConfigurationData.Family;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.network.pattern.PatternProviderConfigurationData;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.parallel.ParallelConfigurationData;
import com.lw.modularmachine.registry.ConfigurationTypes;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class ConfigurationCodecsTest {

    private static final ConfigurationCodecs CARD = ConfigurationTypes.CARD;
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:press");

    @Test
    void everyShapeRoundTripsThroughNbtAndAnExactlyBoundedStream() {
        var reference = new PatternProviderReference(ResourceLocation.parse("minecraft:overworld"), new BlockPos(-3, 64, 99), UUID.randomUUID());
        List<ConfigurationData> samples = List.of(
                new ParallelConfigurationData(0), new ParallelConfigurationData(Integer.MAX_VALUE),
                new PatternProviderConfigurationData(reference),
                new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(List.of())),
                new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(List.of(
                        new FactoryThreadPreset.Thread("一", null, true, 0, 1),
                        new FactoryThreadPreset.Thread("two", MACHINE, false, -27, Integer.MAX_VALUE)))),
                new AutoIoConfigurationData(0),
                new AutoIoConfigurationData(63));
        samples.forEach(data -> roundTrip(CARD, CARD, data));
        for (var family : Family.values()) {
            var group = new InputGroupConfigurationData(family, -1);
            roundTrip(CARD, CARD, group);
            for (int mask : List.of(0, 41)) {
                roundTrip(CARD, CARD, group, new AutoIoConfigurationData(mask));
            }
        }
    }

    private static void roundTrip(ConfigurationCodecs writer, ConfigurationCodecs reader, ConfigurationData... entries) {
        var data = ConfigurationSnapshot.of(entries);
        var nbt = writer.codec().encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        assertEquals(data, reader.codec().parse(NbtOps.INSTANCE, nbt).getOrThrow());
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            writer.streamCodec().encode(buffer, data);
            assertEquals(writer.wireBytes(data), buffer.readableBytes());
            buffer.writeByte(77);
            assertEquals(data, reader.streamCodec().decode(buffer));
            assertEquals(77, buffer.readByte());
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
    }

    @Test
    void summariesRetainTranslationKeysOrderAndColors() {
        var tooltip = new ArrayList<Component>();
        var factory = new FactoryThreadConfigurationData(MACHINE, FactoryThreadPreset.defaults());
        assertEquals(Component.translatable("tooltip.mmcece.configuration_card.type.factory"), factory.typeName());
        factory.appendTooltip(tooltip);
        new InputGroupConfigurationData(Family.FLUID_GROUP, 3).appendTooltip(tooltip);
        new AutoIoConfigurationData(0).appendTooltip(tooltip);
        new ParallelConfigurationData(11).appendTooltip(tooltip);
        new PatternProviderConfigurationData(new PatternProviderReference(MACHINE, new BlockPos(1, 2, 3), UUID.randomUUID())).appendTooltip(tooltip);
        assertEquals(List.of(
                Component.translatable("tooltip.mmcece.configuration_card.channels", 1).withStyle(ChatFormatting.GRAY),
                Component.literal(MACHINE.toString()).withStyle(ChatFormatting.DARK_GRAY),
                Component.translatable("tooltip.mmcece.configuration_card.group", 3).withStyle(ChatFormatting.GRAY),
                Component.translatable("tooltip.mmcece.configuration_card.faces_off").withStyle(ChatFormatting.GRAY),
                Component.translatable("tooltip.mmcece.configuration_card.value", 11).withStyle(ChatFormatting.GRAY),
                Component.translatable("tooltip.mmcece.configuration_card.pattern_target", MACHINE.toString(), "1, 2, 3").withStyle(ChatFormatting.GRAY)), tooltip);
    }

    @Test
    void payloadLengthPrefixChangesAtVarIntBoundaries() {
        for (int length : new int[] { 127, 128, 16383, 16384 }) {
            var empty = new FactoryThreadConfigurationData(MACHINE, FactoryThreadPreset.defaults());
            int remaining = length - (int) empty.payloadBytes();
            int lockLength = remaining - VarInt.getByteSize(remaining);
            var lock = ResourceLocation.parse("a:" + "x".repeat(lockLength - 2));
            var row = new FactoryThreadPreset.Thread("main", lock, true, 0, Integer.MAX_VALUE);
            var data = new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(List.of(row)));
            assertEquals(length, data.payloadBytes());
            roundTrip(CARD, CARD, data);
        }
    }

    @Test
    void snapshotsDetachMutablePositionAndRows() {
        var entries = new ArrayList<ConfigurationData>(List.of(new Example(1)));
        var snapshot = new ConfigurationSnapshot(entries);
        entries.clear();
        assertEquals(List.of(new Example(1)), snapshot.entries());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.entries().clear());
        assertThrows(IllegalArgumentException.class, () -> ConfigurationSnapshot.of());
        assertThrows(IllegalArgumentException.class, () -> ConfigurationSnapshot.of(new Example(1), new Example(2)));
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationSnapshot(java.util.Collections.nCopies(33, new Example(1))));
        var position = new BlockPos.MutableBlockPos(1, 2, 3);
        var address = new PatternProviderConfigurationData(new PatternProviderReference(MACHINE, position, UUID.randomUUID()));
        position.set(5, 6, 7);
        assertEquals(new BlockPos(1, 2, 3), address.reference().position());
        var rows = new ArrayList<>(FactoryThreadPreset.defaults().threads());
        var factory = new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(rows));
        rows.clear();
        assertEquals(1, factory.preset().threads().size());
        assertThrows(UnsupportedOperationException.class, () -> factory.preset().threads().clear());
        assertThrows(IllegalArgumentException.class, () -> new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(rows, 2)));
    }

    @Test
    void newTypeNeedsOnlyAnEntryAndOrderIsIrrelevant() {
        var first = new ConfigurationCodecs(Example.TYPE, ParallelConfigurationData.TYPE);
        var last = new ConfigurationCodecs(ParallelConfigurationData.TYPE, Example.TYPE);
        roundTrip(first, last, new Example(91), new ParallelConfigurationData(10));
        roundTrip(last, first, new ParallelConfigurationData(91));
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationCodecs(Example.TYPE, Example.TYPE));
        assertThrows(IllegalArgumentException.class, () -> CARD.wireBytes(ConfigurationSnapshot.of(new Example(0))));
        assertTrue(CARD.codec().encodeStart(NbtOps.INSTANCE, ConfigurationSnapshot.of(new Example(0))).isError());
    }

    record Example(int number) implements ConfigurationData {

        static final ConfigurationType<Example> TYPE = new ConfigurationType<>(
                ResourceLocation.parse("test:example"), Example.class, Codec.INT.xmap(Example::new, Example::number),
                StreamCodec.of((buffer, value) -> buffer.writeInt(value.number), buffer -> new Example(buffer.readInt())));

        @Override
        public ConfigurationType<Example> type() {
            return TYPE;
        }

        @Override
        public Component typeName() {
            return Component.literal("Example");
        }

        @Override
        public long payloadBytes() {
            return Integer.BYTES;
        }

        @Override
        public void appendTooltip(List<Component> tooltip) {
            tooltip.add(Component.literal(Integer.toString(number)));
        }
    }

    @Test
    void rejectsInvalidPersistenceIncludingLegacyVersionsAndDuplicateRows() {
        String row = "{id:'x',enabled:1,priority:0,parallel_limit:1}";
        for (var invalid : List.of(
                "{version:2,kind:'parallel',number:5,channels:[]}",
                "{version:4,type:'mmcece:parallel',data:1}",
                "{version:5,entries:[]}",
                "{version:5,entries:[{type:'mmcece:auto_io',data:64}]}",
                "{version:5,entries:[{type:'mmcece:auto_io',data:2},{type:'mmcece:auto_io',data:3}]}",
                "{version:5,entries:[{type:'mmcece:input_group',data:{family:'item_group',number:0}}]}",
                "{version:5,entries:[{type:'mmcece:input_group',data:{family:'item_group',number:0}},{type:'mmcece:auto_io',data:7}]}",
                "{version:5,entries:[{type:'mmcece:factory_threads',data:{machine:'mmcece:m',threads:[{id:'x',enabled:1,priority:0,parallel_limit:0}]}}]}",
                "{version:5,entries:[{type:'mmcece:factory_threads',data:{machine:'mmcece:m',threads:[{id:'x',enabled:1,priority:0,parallel_limit:1,locked_recipe:'bad id'}]}}]}",
                "{version:5,entries:[{type:'mmcece:input_group',data:{family:'unknown',number:1}}]}",
                "{version:3,type:'mmcece:parallel',data:1}",
                "{version:5,entries:[{type:'test:example',data:0}]}",
                "{version:5,entries:[{type:'mmcece:parallel',data:-1}]}",
                "{version:5,entries:[{type:'mmcece:parallel',data:4294967296}]}",
                "{version:5,entries:[{type:'mmcece:parallel',data:0.5}]}",
                "{version:5.1,entries:[{type:'mmcece:parallel',data:1}]}",
                "{version:5,entries:[{type:'mmcece:pattern_provider',data:{}}]}",
                "{version:5,entries:[{type:'mmcece:factory_threads',data:{machine:'mmcece:" + "a".repeat(250) + "',threads:[]}}]}",
                "{version:5,entries:[{type:'mmcece:factory_threads',data:{machine:'mmcece:m',threads:[" + row + "," + row + "]}}]}")) {
            var result = CARD.codec().parse(JsonOps.INSTANCE, JsonParser.parseString(invalid));
            assertTrue(result.isError(), invalid);
            assertTrue(result.resultOrPartial().isEmpty(), invalid);
        }
    }

    @Test
    void floatTagsPreserveTheRepresentedIntegerAndRejectInvalidValues() {
        for (int value : new int[] { 123456792, -123456792, Integer.MIN_VALUE, 2147483520, 0 }) {
            assertEquals(value, ConfigurationCodecs.INTEGER.parse(NbtOps.INSTANCE, FloatTag.valueOf(value)).getOrThrow());
        }
        for (float value : new float[] { Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, 1.5f, -0.5f, Float.MIN_VALUE,
                0x1p31f, Math.nextDown(-0x1p31f) }) {
            var result = ConfigurationCodecs.INTEGER.parse(NbtOps.INSTANCE, FloatTag.valueOf(value));
            assertTrue(result.resultOrPartial().isEmpty(), Float.toString(value));
        }
    }

    @Test
    void providerNumbersMustBeExactBeforeConversion() {
        for (var number : List.of("4294967296", "-4294967296", "0.5", "-1.5")) {
            rejectProvider("[" + number + ",64,0]", "[1,2,3,4]");
            rejectProvider("[0,64,0]", "[1,2,3," + number + "]");
        }
        rejectProvider("[0,64]", "[1,2,3,4]");
        rejectProvider("[0,64,0]", "[1,2,3,4,5]");
        rejectProvider("[0,2048,0]", "[1,2,3,4]");
    }

    private static void rejectProvider(String position, String provider) {
        var json = "{version:5,entries:[{type:'mmcece:pattern_provider',data:{dimension:'minecraft:overworld',position:" + position + ",provider:" + provider + "}}]}";
        var result = CARD.codec().parse(JsonOps.INSTANCE, JsonParser.parseString(json));
        assertTrue(result.isError(), json);
        assertTrue(result.resultOrPartial().isEmpty(), json);
    }

    @Test
    void rejectsUnknownTruncatedOversizedAndMalformedStreams() {
        reject(buffer -> buffer.writeVarInt(4));
        reject(buffer -> buffer.writeVarInt(5).writeResourceLocation(ParallelConfigurationData.TYPE.id()).writeVarInt(4).writeInt(1));
        for (int n : new int[] { 0, -1, 33, Integer.MAX_VALUE }) {
            reject(buffer -> buffer.writeVarInt(6).writeVarInt(n).writeZero(100));
        }
        reject(buffer -> {
            buffer.writeVarInt(6).writeVarInt(2);
            for (int i = 0; i < 2; i++) {
                buffer.writeResourceLocation(AutoIoConfigurationData.TYPE.id()).writeVarInt(1).writeByte(i);
            }
        });
        reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(Example.TYPE.id()));
        reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(ParallelConfigurationData.TYPE.id()).writeVarInt(Integer.MAX_VALUE));
        reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(ParallelConfigurationData.TYPE.id()).writeVarInt(-1));
        reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(ParallelConfigurationData.TYPE.id()).writeVarInt(4).writeInt(-1));
        reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(ParallelConfigurationData.TYPE.id()).writeVarInt(5).writeLong(1));
        reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(InputGroupConfigurationData.TYPE.id()).writeVarInt(5).writeByte(6).writeInt(1));
        reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(AutoIoConfigurationData.TYPE.id()).writeVarInt(1).writeByte(64));
        for (int count : new int[] { -1, Integer.MAX_VALUE }) {
            reject(buffer -> buffer.writeVarInt(6).writeVarInt(1).writeResourceLocation(FactoryThreadConfigurationData.TYPE.id())
                    .writeVarInt(9).writeUtf("a:b").writeVarInt(count));
        }
    }

    private static void reject(Consumer<FriendlyByteBuf> write) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            write.accept(buffer);
            assertThrows(IllegalArgumentException.class, () -> CARD.streamCodec().decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
