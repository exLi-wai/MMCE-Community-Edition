package com.lw.modularmachine.network.selection;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.selection.RangedSelectionExportFile;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionFiles;
import com.lw.modularmachine.network.MachineNetwork;

import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.Objects;
import java.util.UUID;

import static com.lw.modularmachine.machine.selection.RangedSelectionExportFile.MAX_TARGET_NAME_LENGTH;

/**
 * Internal bounded transfer of a preview export to its server-owned
 * destination.
 */
public final class RangedSelectionExportPayloads {

    public static final int CHUNK_BYTES = 24 * 1024;
    public static final int MAX_BYTES = (int) MachineDefinitionFiles.MAX_FILE_BYTES;
    private static final int MAX_PATH = 4096;
    public static final MachineNetwork.Message<Begin> BEGIN = MachineNetwork.message(Begin.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "ranged_selection_export_begin"));
    public static final MachineNetwork.Message<Chunk> CHUNK = MachineNetwork.message(Chunk.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "ranged_selection_export_chunk"));
    public static final MachineNetwork.Message<Cancel> CANCEL = MachineNetwork.message(Cancel.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "ranged_selection_export_cancel"));
    public static final MachineNetwork.Message<Reply> REPLY = MachineNetwork.message(Reply.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "ranged_selection_export_reply"));

    private RangedSelectionExportPayloads() {}

    public record Begin(
                        UUID request,
                        ResourceLocation dimension,
                        String name,
                        boolean append,
                        MachineOrientation orientation,
                        int totalBytes) {

        public Begin {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(orientation, "orientation");
            RangedSelectionExportFile.validateStem(name, append);
            if (totalBytes <= 0 || totalBytes > MAX_BYTES) {
                throw new IllegalArgumentException("Invalid ranged selection export header");
            }
        }
    }

    public record Chunk(UUID request, int offset, byte[] bytes) {

        public Chunk {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(bytes, "bytes");
            if (offset < 0 || offset >= MAX_BYTES || bytes.length == 0 || bytes.length > CHUNK_BYTES || bytes.length > MAX_BYTES - offset) {
                throw new IllegalArgumentException("Invalid ranged selection export chunk");
            }
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public record Cancel(UUID request) {

        public Cancel {
            Objects.requireNonNull(request, "request");
        }
    }

    public enum State {
        UPLOAD,
        SAVED,
        FAILED
    }

    public record Reply(UUID request, State state, int nextOffset, String name, String path, Component message) {

        public Reply {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(message, "message");
            if (state == State.SAVED || !name.isEmpty()) {
                RangedSelectionExportFile.validateStem(name, true);
            }
            if (nextOffset < 0 || nextOffset > MAX_BYTES || path.length() > MAX_PATH || message.getString().length() > MAX_PATH) {
                throw new IllegalArgumentException("Invalid ranged selection export reply");
            }
        }
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, Begin> BEGIN_CODEC = StreamCodec
            .of(RangedSelectionExportPayloads::writeBegin, RangedSelectionExportPayloads::readBegin);
    public static final StreamCodec<RegistryFriendlyByteBuf, Reply> REPLY_CODEC = StreamCodec
            .of(RangedSelectionExportPayloads::writeReply, RangedSelectionExportPayloads::readReply);
    public static final StreamCodec<RegistryFriendlyByteBuf, Chunk> CHUNK_CODEC = StreamCodec.of(RangedSelectionExportPayloads::writeChunk, RangedSelectionExportPayloads::readChunk);
    public static final StreamCodec<RegistryFriendlyByteBuf, Cancel> CANCEL_CODEC = StreamCodec.of(
            (buffer, payload) -> buffer.writeUUID(payload.request()), buffer -> new Cancel(buffer.readUUID()));

    public static void begin(Begin value) {
        MachineNetwork.sendToServer(BEGIN, value);
    }

    public static void chunk(Chunk value) {
        MachineNetwork.sendToServer(CHUNK, value);
    }

    public static void cancel(UUID request) {
        MachineNetwork.sendToServer(CANCEL, new Cancel(request));
    }

    public static void reply(ServerPlayer player, Reply value) {
        MachineNetwork.sendToPlayer(player, REPLY, value);
    }

    private static void writeBegin(RegistryFriendlyByteBuf buffer, Begin value) {
        buffer.writeUUID(value.request());
        buffer.writeResourceLocation(value.dimension());
        buffer.writeUtf(value.name(), MAX_TARGET_NAME_LENGTH);
        buffer.writeBoolean(value.append());
        buffer.writeEnum(value.orientation().front());
        buffer.writeByte(value.orientation().roll());
        buffer.writeVarInt(value.totalBytes());
    }

    private static Begin readBegin(RegistryFriendlyByteBuf buffer) {
        return new Begin(
                buffer.readUUID(),
                buffer.readResourceLocation(),
                buffer.readUtf(MAX_TARGET_NAME_LENGTH),
                buffer.readBoolean(),
                MachineOrientation.of(buffer.readEnum(Direction.class), buffer.readUnsignedByte()),
                buffer.readVarInt());
    }

    private static void writeChunk(RegistryFriendlyByteBuf buffer, Chunk value) {
        buffer.writeUUID(value.request());
        buffer.writeVarInt(value.offset());
        buffer.writeByteArray(value.bytes());
    }

    private static Chunk readChunk(RegistryFriendlyByteBuf buffer) {
        return new Chunk(buffer.readUUID(), buffer.readVarInt(), buffer.readByteArray(CHUNK_BYTES));
    }

    private static void writeReply(RegistryFriendlyByteBuf buffer, Reply value) {
        buffer.writeUUID(value.request());
        buffer.writeEnum(value.state());
        buffer.writeVarInt(value.nextOffset());
        buffer.writeUtf(value.name(), MAX_TARGET_NAME_LENGTH);
        buffer.writeUtf(value.path(), MAX_PATH);
        ComponentSerialization.STREAM_CODEC.encode(buffer, value.message());
    }

    private static Reply readReply(RegistryFriendlyByteBuf buffer) {
        return new Reply(
                buffer.readUUID(),
                buffer.readEnum(State.class),
                buffer.readVarInt(),
                buffer.readUtf(MAX_TARGET_NAME_LENGTH),
                buffer.readUtf(MAX_PATH),
                ComponentSerialization.STREAM_CODEC.decode(buffer));
    }
}
