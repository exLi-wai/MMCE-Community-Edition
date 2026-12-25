package com.lw.modularmachine.network;

import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.connection.ConnectionType;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

final class StreamCodecCompatibilityTest {

    private static final BlockPos POSITION = new BlockPos(-33_554_432, -2048, 33_554_431);
    private static final UUID ID = UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210");
    private static final ResourceLocation DIMENSION = ResourceLocation.parse("minecraft:the_nether");
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:press");
    private static final int GUI_LIMIT = 65_536;

    private static RegistryFriendlyByteBuf newBuffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
    }

    // Keep the reference format independent of production codecs, including the shared menu header.
    private static void writeMenu(FriendlyByteBuf buffer, int containerId, BlockPos position, UUID id, long revision) {
        buffer.writeVarInt(containerId);
        buffer.writeBlockPos(position);
        buffer.writeUUID(id);
        buffer.writeVarLong(revision);
    }

    private static final Wire<GroupInputPayloads.Status> GROUP_STATUS = new Wire<>(
            GroupInputPayloads.STATUS_CODEC,
            (buffer, value) -> {
                writeMenu(buffer, value.containerId(), value.position(), value.session(), value.revision());
                buffer.writeInt(value.group());
                buffer.writeVarInt(value.preferredGroup());
                buffer.writeBoolean(value.editable());
            },
            buffer -> new GroupInputPayloads.Status(
                    buffer.readVarInt(),
                    buffer.readBlockPos(),
                    buffer.readUUID(),
                    buffer.readVarLong(),
                    buffer.readInt(),
                    buffer.readVarInt(),
                    buffer.readBoolean()));
    private static final Wire<GroupInputPayloads.Action> GROUP_ACTION = new Wire<>(
            GroupInputPayloads.ACTION_CODEC,
            (buffer, value) -> {
                writeMenu(buffer, value.containerId(), value.position(), value.session(), value.revision());
                buffer.writeInt(value.group());
            },
            buffer -> new GroupInputPayloads.Action(
                    buffer.readVarInt(),
                    buffer.readBlockPos(),
                    buffer.readUUID(),
                    buffer.readVarLong(),
                    buffer.readInt()));
    private static final Wire<ParallelControllerPayloads.Status> PARALLEL_STATUS = new Wire<>(
            ParallelControllerPayloads.STATUS_CODEC,
            (buffer, value) -> {
                writeMenu(buffer, value.containerId(), value.position(), value.instance(), value.revision());
                buffer.writeVarInt(value.maximum());
                buffer.writeVarInt(value.value());
                buffer.writeBoolean(value.editable());
            },
            buffer -> new ParallelControllerPayloads.Status(
                    buffer.readVarInt(),
                    buffer.readBlockPos(),
                    buffer.readUUID(),
                    buffer.readVarLong(),
                    buffer.readVarInt(),
                    buffer.readVarInt(),
                    buffer.readBoolean()));
    private static final Wire<ParallelControllerPayloads.Action> PARALLEL_ACTION = new Wire<>(
            ParallelControllerPayloads.ACTION_CODEC,
            (buffer, value) -> {
                writeMenu(buffer, value.containerId(), value.position(), value.instance(), value.revision());
                buffer.writeVarInt(value.maximum());
                buffer.writeVarInt(value.value());
            },
            buffer -> new ParallelControllerPayloads.Action(
                    buffer.readVarInt(),
                    buffer.readBlockPos(),
                    buffer.readUUID(),
                    buffer.readVarLong(),
                    buffer.readVarInt(),
                    buffer.readVarInt()));
    private static final Wire<ControllerGuiDataPayloads.Update> GUI = new Wire<>(
            ControllerGuiDataPayloads.CODEC,
            (buffer, value) -> {
                buffer.writeVarInt(value.containerId());
                buffer.writeResourceLocation(value.dimension());
                buffer.writeBlockPos(value.position());
                buffer.writeResourceLocation(value.machine());
                buffer.writeUtf(value.customData(), GUI_LIMIT);
            },
            buffer -> new ControllerGuiDataPayloads.Update(
                    buffer.readVarInt(),
                    buffer.readResourceLocation(),
                    buffer.readBlockPos(),
                    buffer.readResourceLocation(),
                    buffer.readUtf(GUI_LIMIT)));
    private static final Wire<MachineColorPayloads.Update> COLOR = new Wire<>(
            MachineColorPayloads.CODEC,
            (buffer, value) -> {
                buffer.writeResourceLocation(value.dimension());
                buffer.writeBlockPos(value.position());
                buffer.writeInt(value.color());
            },
            buffer -> new MachineColorPayloads.Update(buffer.readResourceLocation(), buffer.readBlockPos(), buffer.readInt()));

    @Test
    void inputGroupUsesFourBytesForSharedAndPositiveGroups() {
        for (int group : new int[] { -1, 1, 128, Integer.MAX_VALUE }) {
            GROUP_STATUS.assertCompatible(new GroupInputPayloads.Status(128, POSITION, ID, Long.MAX_VALUE, group, 16_384, group == -1));
            GROUP_ACTION.assertCompatible(new GroupInputPayloads.Action(0, POSITION, ID, 0, group));
        }
    }

    @Test
    void inputGroupRejectsZeroAndUnknownNegativeGroupsInBothDirections() {
        for (int group : new int[] { 0, -2, Integer.MIN_VALUE }) {
            GROUP_ACTION.assertRejected(IllegalArgumentException.class, buffer -> {
                writeMenu(buffer, 1, POSITION, ID, 2);
                buffer.writeInt(group);
            });
            GROUP_STATUS.assertRejected(IllegalArgumentException.class, buffer -> {
                writeMenu(buffer, 1, POSITION, ID, 2);
                buffer.writeInt(group);
                buffer.writeVarInt(1);
                buffer.writeBoolean(true);
            });
        }
        GROUP_STATUS.assertRejected(IllegalArgumentException.class, buffer -> {
            writeMenu(buffer, 1, POSITION, ID, 2);
            buffer.writeInt(-1);
            buffer.writeVarInt(0);
            buffer.writeBoolean(false);
        });
    }

    @Test
    void parallelControllerPreservesVarIntsAndBothEditableStates() {
        for (int value : new int[] { 0, 127, 128, Integer.MAX_VALUE }) {
            PARALLEL_STATUS.assertCompatible(new ParallelControllerPayloads.Status(
                    Integer.MAX_VALUE,
                    POSITION,
                    ID,
                    128,
                    Integer.MAX_VALUE,
                    value,
                    value != 0));
            PARALLEL_ACTION.assertCompatible(new ParallelControllerPayloads.Action(1, POSITION, ID, Long.MAX_VALUE, Integer.MAX_VALUE, value));
        }
    }

    @Test
    void parallelControllerRejectsInvalidMaximumAndOutOfRangeValues() {
        PARALLEL_STATUS.assertRejected(IllegalArgumentException.class, buffer -> {
            writeMenu(buffer, 1, POSITION, ID, 2);
            buffer.writeVarInt(0);
            buffer.writeVarInt(0);
            buffer.writeBoolean(true);
        });
        PARALLEL_ACTION.assertRejected(IllegalArgumentException.class, buffer -> {
            writeMenu(buffer, 1, POSITION, ID, 2);
            buffer.writeVarInt(127);
            buffer.writeVarInt(128);
        });
    }

    @Test
    void menuMessagesStillRejectNegativeContainerIdsAndRevisions() {
        GROUP_ACTION.assertRejected(IllegalArgumentException.class, buffer -> {
            writeMenu(buffer, -1, POSITION, ID, 0);
            buffer.writeInt(-1);
        });
        PARALLEL_STATUS.assertRejected(IllegalArgumentException.class, buffer -> {
            writeMenu(buffer, 0, POSITION, ID, -1);
            buffer.writeVarInt(1);
            buffer.writeVarInt(0);
            buffer.writeBoolean(false);
        });
    }

    @Test
    void controllerGuiPreservesUtf8AndAcceptsExactlyTheByteBudget() {
        GUI.assertCompatible(new ControllerGuiDataPayloads.Update(0, DIMENSION, POSITION, MACHINE, "{}"));
        GUI.assertCompatible(new ControllerGuiDataPayloads.Update(128, DIMENSION, POSITION, MACHINE, "{\"text\":\"机器🔧\"}"));
        String maximum = "{\"x\":\"" + "a".repeat(GUI_LIMIT - 8) + "\"}";
        GUI.assertCompatible(new ControllerGuiDataPayloads.Update(Integer.MAX_VALUE, DIMENSION, POSITION, MACHINE, maximum));
    }

    @Test
    void controllerGuiRejectsEmptyJsonAndDistinguishesCharacterAndByteLimits() {
        GUI.assertRejected(IllegalArgumentException.class, buffer -> writeGuiData(buffer, ""));
        String tooManyBytes = "{\"x\":\"" + "界".repeat((GUI_LIMIT - 8) / 3 + 1) + "\"}";
        GUI.assertRejected(IllegalArgumentException.class, buffer -> writeGuiData(buffer, tooManyBytes));
        String tooManyCharacters = "{\"x\":\"" + "a".repeat(GUI_LIMIT - 7) + "\"}";
        GUI.assertRejected(DecoderException.class, buffer -> writeGuiData(buffer, tooManyCharacters));
    }

    private static void writeGuiData(FriendlyByteBuf buffer, String data) {
        buffer.writeVarInt(1);
        buffer.writeResourceLocation(DIMENSION);
        buffer.writeBlockPos(POSITION);
        buffer.writeResourceLocation(MACHINE);
        buffer.writeUtf(data, GUI_LIMIT + 1);
    }

    @Test
    void machineColorPreservesPackedPositionAndFixedWidthRgb() {
        for (int rgb : new int[] { 0, 0x12AB34, 0xFFFFFF }) {
            COLOR.assertCompatible(new MachineColorPayloads.Update(DIMENSION, POSITION, rgb));
        }
        COLOR.assertRejected(IllegalArgumentException.class, buffer -> {
            buffer.writeResourceLocation(DIMENSION);
            buffer.writeBlockPos(POSITION);
            buffer.writeInt(0x1000000);
        });
    }

    @Test
    void resourceLocationRetainsDefaultUtfLimitOnBothReadAndWrite() {
        var longest = ResourceLocation.parse("a:" + "b".repeat(32_765));
        COLOR.assertCompatible(new MachineColorPayloads.Update(longest, POSITION, 1));
        var oversized = ResourceLocation.parse(longest + "b");
        var update = new MachineColorPayloads.Update(oversized, POSITION, 1);
        var buffer = newBuffer();
        try {
            assertThrowsExactly(EncoderException.class, () -> COLOR.legacyWrite().accept(buffer, update));
            assertThrowsExactly(EncoderException.class, () -> MachineColorPayloads.CODEC.encode(buffer, update));
            assertEquals(0, buffer.writerIndex());
        } finally {
            buffer.release();
        }
        COLOR.assertRejected(DecoderException.class, out -> out.writeUtf(oversized.toString(), 32_768));
    }

    private record Wire<T>(
                           StreamCodec<RegistryFriendlyByteBuf, T> codec,
                           BiConsumer<FriendlyByteBuf, T> legacyWrite,
                           Function<FriendlyByteBuf, T> legacyRead) {

        void assertCompatible(T value) {
            var golden = newBuffer();
            var actual = newBuffer();
            try {
                legacyWrite.accept(golden, value);
                codec.encode(actual, value);
                assertArrayEquals(ByteBufUtil.getBytes(golden), ByteBufUtil.getBytes(actual));
                assertEquals(value, codec.decode(golden));
                assertEquals(0, golden.readableBytes());
                assertEquals(value, legacyRead.apply(actual));
                assertEquals(0, actual.readableBytes());

                golden.setIndex(0, golden.writerIndex() - 1);
                assertSameFailure(golden, RuntimeException.class);
            } finally {
                golden.release();
                actual.release();
            }
        }

        void assertRejected(Class<? extends RuntimeException> expected, Consumer<FriendlyByteBuf> writeInvalid) {
            var buffer = newBuffer();
            try {
                writeInvalid.accept(buffer);
                assertSameFailure(buffer, expected);
            } finally {
                buffer.release();
            }
        }

        private void assertSameFailure(RegistryFriendlyByteBuf buffer, Class<? extends RuntimeException> expected) {
            var legacyFailure = assertThrows(expected, () -> legacyRead.apply(buffer));
            int consumed = buffer.readerIndex();
            buffer.readerIndex(0);
            assertThrowsExactly(legacyFailure.getClass(), () -> codec.decode(buffer));
            assertEquals(consumed, buffer.readerIndex());
        }
    }
}
