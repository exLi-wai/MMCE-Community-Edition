package com.lw.modularmachine.network.selection;

import com.lw.modularmachine.machine.selection.RangedSelectionData.*;
import com.lw.modularmachine.machine.selection.RangedSelectionExportFile;
import com.lw.modularmachine.machine.selection.RangedSelectionService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.network.assembly.ProjectionPayloads;
import com.lw.modularmachine.util.minecraft.network.BlockPosCodecs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Internal bounded editor messages retained for reuse. The old protocol is not
 * registered while the ranged tool's GUI and interactions are being rewritten.
 */
public final class RangedSelectionPayloads {

    private static final CustomPacketPayload.Type<ActionPacket> ACTION = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath("mmcece", "ranged_selection_action"));
    private static final CustomPacketPayload.Type<StatePacket> STATE = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath("mmcece", "ranged_selection_state"));
    private static final CustomPacketPayload.Type<Preview> PREVIEW = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath("mmcece", "ranged_selection_preview"));
    private static Consumer<Snapshot> receiver = ignored -> {};
    private static Consumer<Preview> previewReceiver = ignored -> {};

    private RangedSelectionPayloads() {}

    private record ActionPacket(Request request) implements CustomPacketPayload {

        @Override
        public Type<ActionPacket> type() {
            return ACTION;
        }
    }

    private record StatePacket(Snapshot snapshot) implements CustomPacketPayload {

        @Override
        public Type<StatePacket> type() {
            return STATE;
        }
    }

    public record Preview(UUID session, long revision, long request, int color, ProjectionPayloads.Snapshot preview)
            implements
            CustomPacketPayload {

        public Preview {
            Objects.requireNonNull(session);
            Objects.requireNonNull(preview);
            if (revision < 0 || request < 0 || (color & ~0xFFFFFF) != 0 || request != preview.request()) {
                throw new IllegalArgumentException("Invalid ranged selection preview");
            }
        }

        @Override
        public Type<Preview> type() {
            return PREVIEW;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("5");
        registrar.playToServer(
                ACTION,
                StreamCodec.of(
                        (buffer, packet) -> writeRequest(buffer, packet.request()),
                        buffer -> new ActionPacket(readRequest(buffer))),
                (packet, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        RangedSelectionService.handle(player, packet.request());
                    }
                }));
        registrar.playToClient(
                STATE,
                StreamCodec.of(
                        (buffer, packet) -> writeSnapshot(buffer, packet.snapshot()),
                        buffer -> new StatePacket(readSnapshot(buffer))),
                (packet, context) -> context.enqueueWork(() -> receiver.accept(packet.snapshot())));
        registrar.playToClient(PREVIEW, StreamCodec.of((buffer, packet) -> {
            buffer.writeUUID(packet.session());
            buffer.writeVarLong(packet.revision());
            buffer.writeVarLong(packet.request());
            buffer.writeInt(packet.color());
            ProjectionPayloads.write(buffer, packet.preview());
        },
                buffer -> new Preview(
                        buffer.readUUID(),
                        buffer.readVarLong(),
                        buffer.readVarLong(),
                        buffer.readInt(),
                        ProjectionPayloads.read(buffer))),
                (packet, context) -> context.enqueueWork(() -> previewReceiver.accept(packet)));
    }

    public static void setReceiver(Consumer<Snapshot> value) {
        receiver = Objects.requireNonNull(value);
    }

    public static void setPreviewReceiver(Consumer<Preview> value) {
        previewReceiver = Objects.requireNonNull(value);
    }

    public static void request(Request request) {
        PacketDistributor.sendToServer(new ActionPacket(request));
    }

    public static void send(ServerPlayer player, Snapshot snapshot) {
        PacketDistributor.sendToPlayer(player, new StatePacket(snapshot));
    }

    public static int sendPreviewChunk(ServerPlayer player, UUID session, long revision, long request, int color, ResourceLocation dimension, ResourceLocation machine, List<ProjectionPayloads.Entry> entries, int start) {
        int end = ProjectionPayloads.chunkEnd(entries, start);
        var preview = new ProjectionPayloads.Snapshot(
                request,
                revision,
                dimension,
                machine,
                BlockPos.ZERO,
                start,
                entries.size(),
                entries.subList(start, end));
        PacketDistributor.sendToPlayer(player, new Preview(session, revision, request, color, preview));
        return end;
    }

    private static void writeRequest(RegistryFriendlyByteBuf buffer, Request request) {
        buffer.writeUUID(request.session());
        buffer.writeVarLong(request.revision());
        buffer.writeEnum(request.action());
        buffer.writeEnum(request.target());
        buffer.writeInt(request.index());
        buffer.writeUtf(request.value(), Request.valueLength(request.action()));
        writeSettings(buffer, request.settings());
        buffer.writeBoolean(request.includeAir());
        buffer.writeBoolean(request.partEdit() != null);
        if (request.partEdit() != null) {
            writePartEdit(buffer, request.partEdit());
        }
    }

    private static Request readRequest(RegistryFriendlyByteBuf buffer) {
        var session = buffer.readUUID();
        long revision = buffer.readVarLong();
        var action = buffer.readEnum(Action.class);
        var target = buffer.readEnum(PickTarget.class);
        int index = buffer.readInt();
        var value = buffer.readUtf(Request.valueLength(action));
        var settings = readSettings(buffer);
        boolean includeAir = buffer.readBoolean();
        PartEdit edit = null;
        if (buffer.readBoolean()) {
            edit = readPartEdit(buffer);
        }

        return new Request(session, revision, action, target, index, value, settings, includeAir, edit);
    }

    private static void writePartEdit(RegistryFriendlyByteBuf buffer, PartEdit edit) {
        buffer.writeUtf(edit.blocks(), 4096);
        buffer.writeUtf(edit.properties(), 4096);
        buffer.writeUtf(edit.propertiesSpace(), 5);
        buffer.writeBoolean(edit.changeSelector());
        buffer.writeUtf(edit.selector(), 64);
    }

    private static PartEdit readPartEdit(RegistryFriendlyByteBuf buffer) {
        return new PartEdit(
                buffer.readUtf(4096),
                buffer.readUtf(4096),
                buffer.readUtf(5),
                buffer.readBoolean(),
                buffer.readUtf(64));
    }

    private static void writeSettings(RegistryFriendlyByteBuf buffer, Settings settings) {
        buffer.writeUtf(settings.id(), 64);
        buffer.writeVarInt(settings.minimum());
        buffer.writeVarInt(settings.maximum());
        buffer.writeEnum(settings.direction());
        buffer.writeVarInt(settings.gap());
        buffer.writeBoolean(settings.customStep());
        BlockPosCodecs.INT_VECTOR.encode(buffer, settings.step());
        buffer.writeBoolean(settings.customOrigin());
        BlockPosCodecs.INT_VECTOR.encode(buffer, settings.origin());
        buffer.writeVarInt(settings.sampleLength());
        buffer.writeUtf(settings.selector(), 64);
    }

    private static Settings readSettings(RegistryFriendlyByteBuf buffer) {
        return new Settings(
                buffer.readUtf(64),
                buffer.readVarInt(),
                buffer.readVarInt(),
                buffer.readEnum(Direction.class),
                buffer.readVarInt(),
                buffer.readBoolean(),
                BlockPosCodecs.INT_VECTOR.decode(buffer),
                buffer.readBoolean(),
                BlockPosCodecs.INT_VECTOR.decode(buffer),
                buffer.readVarInt(),
                buffer.readUtf(64));
    }

    private static void writeSnapshot(RegistryFriendlyByteBuf buffer, Snapshot snapshot) {
        buffer.writeUUID(snapshot.session());
        buffer.writeVarLong(snapshot.revision());
        buffer.writeResourceLocation(snapshot.dimension());
        buffer.writeBoolean(snapshot.open());
        buffer.writeBoolean(snapshot.close());
        buffer.writeBoolean(snapshot.append());
        buffer.writeUtf(snapshot.fileToken(), 256);
        buffer.writeUtf(snapshot.fileLabel(), 1024);
        buffer.writeUtf(snapshot.fileName(), RangedSelectionExportFile.MAX_BASE_INPUT_LENGTH);
        buffer.writeBoolean(snapshot.includeAir());
        writeBox(buffer, snapshot.main());
        buffer.writeVarInt(snapshot.segments().size());
        for (var segment : snapshot.segments()) {
            writeSettings(buffer, segment.settings());
            writeBox(buffer, segment.body());
            writeBox(buffer, segment.start());
            writeBox(buffer, segment.end());
        }
        buffer.writeVarInt(snapshot.selected());
        buffer.writeEnum(snapshot.picking());
        buffer.writeBoolean(snapshot.first() != null);
        if (snapshot.first() != null) {
            BlockPosCodecs.INT_VECTOR.encode(buffer, snapshot.first());
        }
        ComponentSerialization.STREAM_CODEC.encode(buffer, snapshot.status());
        buffer.writeBoolean(snapshot.busy());
        buffer.writeVarInt(snapshot.files().size());
        for (var file : snapshot.files()) {
            buffer.writeUtf(file.token(), 256);
            buffer.writeResourceLocation(file.machine());
            buffer.writeUtf(file.path(), 1024);
            buffer.writeUtf(file.label(), MachineDefinition.MAX_TRANSLATION_KEY_LENGTH);
        }
        buffer.writeVarInt(snapshot.filePage());
        buffer.writeVarInt(snapshot.filePages());
        buffer.writeBoolean(snapshot.hasResult());
        buffer.writeBoolean(snapshot.partEditor() != null);
        if (snapshot.partEditor() != null) {
            var editor = snapshot.partEditor();
            BlockPosCodecs.INT_VECTOR.encode(buffer, editor.position());
            buffer.writeUtf(editor.observedBlock(), 512);
            buffer.writeUtf(editor.observedProperties(), 4096);
            writePartEdit(buffer, editor.edit());
        }
        buffer.writeVarInt(snapshot.partEdits());
    }

    private static Snapshot readSnapshot(RegistryFriendlyByteBuf buffer) {
        var session = buffer.readUUID();
        long revision = buffer.readVarLong();
        var dimension = buffer.readResourceLocation();
        boolean open = buffer.readBoolean(), close = buffer.readBoolean(), append = buffer.readBoolean();
        String token = buffer.readUtf(256), label = buffer.readUtf(1024),
                name = buffer.readUtf(RangedSelectionExportFile.MAX_BASE_INPUT_LENGTH);
        boolean air = buffer.readBoolean();
        var main = readBox(buffer);
        int count = count(buffer, buffer.readableBytes() / 6);
        var segments = new ArrayList<Segment>(count);
        for (int i = 0; i < count; i++) {
            segments.add(new Segment(readSettings(buffer), readBox(buffer), readBox(buffer), readBox(buffer)));
        }
        int selected = buffer.readVarInt();
        var picking = buffer.readEnum(PickTarget.class);
        BlockPos first = null;
        if (buffer.readBoolean()) {
            first = BlockPosCodecs.INT_VECTOR.decode(buffer);
        }
        var status = ComponentSerialization.STREAM_CODEC.decode(buffer);
        boolean busy = buffer.readBoolean();
        int fileCount = count(buffer, 32);
        var files = new ArrayList<FileOption>(fileCount);
        for (int i = 0; i < fileCount; i++) {
            files.add(
                    new FileOption(
                            buffer.readUtf(256),
                            buffer.readResourceLocation(),
                            buffer.readUtf(1024),
                            buffer.readUtf(MachineDefinition.MAX_TRANSLATION_KEY_LENGTH)));
        }
        int filePage = buffer.readVarInt();
        int filePages = buffer.readVarInt();
        boolean hasResult = buffer.readBoolean();
        PartEditor editor = null;
        if (buffer.readBoolean()) {
            editor = new PartEditor(
                    BlockPosCodecs.INT_VECTOR.decode(buffer),
                    buffer.readUtf(512),
                    buffer.readUtf(4096),
                    readPartEdit(buffer));
        }

        return new Snapshot(
                session,
                revision,
                dimension,
                open,
                close,
                append,
                token,
                label,
                name,
                air,
                main,
                segments,
                selected,
                picking,
                first,
                status,
                busy,
                files,
                filePage,
                filePages,
                hasResult,
                editor,
                editCount(buffer));
    }

    private static int editCount(RegistryFriendlyByteBuf buffer) {
        int edits = buffer.readVarInt();
        if (edits < 0)
            throw new IllegalArgumentException("Negative part edit count");
        return edits;
    }

    private static int count(RegistryFriendlyByteBuf buffer, int maximum) {
        int count = buffer.readVarInt();
        if (count < 0 || count > maximum) {
            throw new IllegalArgumentException("Oversized ranged selection message");
        }
        return count;
    }

    private static void writeBox(RegistryFriendlyByteBuf buffer, Box box) {
        buffer.writeBoolean(box != null);
        if (box != null) {
            BlockPosCodecs.INT_VECTOR.encode(buffer, box.first());
            BlockPosCodecs.INT_VECTOR.encode(buffer, box.second());
        }
    }

    private static Box readBox(RegistryFriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) {
            return null;
        }

        return new Box(BlockPosCodecs.INT_VECTOR.decode(buffer), BlockPosCodecs.INT_VECTOR.decode(buffer));
    }
}
