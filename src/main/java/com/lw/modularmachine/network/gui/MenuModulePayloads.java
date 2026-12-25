package com.lw.modularmachine.network.gui;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.lw.modularmachine.menu.module.ModuleCodecRegistry.MAX_ACTION_BYTES;
import static com.lw.modularmachine.menu.module.ModuleCodecRegistry.MAX_STATE_BYTES;

/** Optional v1 companion messages keep the vanilla menu opening buffer intact. */
public final class MenuModulePayloads {

    public static final int VERSION = 1;
    public static final CustomPacketPayload.Type<MenuOpenData> OPEN = type("menu_modules_open");
    public static final CustomPacketPayload.Type<ModuleStateUpdate> STATE = type("menu_module_state");
    public static final CustomPacketPayload.Type<ModuleActionRequest> ACTION = type("menu_module_action");
    public static final CustomPacketPayload.Type<ModuleActionResult> RESULT = type("menu_module_result");
    public static final CustomPacketPayload.Type<ModuleResyncRequest> RESYNC = type("menu_module_resync");

    public enum ResultCode {
        OK,
        REJECTED,
        CONFLICT,
        STALE
    }

    private MenuModulePayloads() {}

    private static <P extends CustomPacketPayload> CustomPacketPayload.Type<P> type(String path) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, path));
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(Integer.toString(VERSION)).optional()
                .playToClient(OPEN, OPEN_CODEC, MenuModuleNetwork::receive)
                .playToClient(STATE, STATE_CODEC, MenuModuleNetwork::receive)
                .playToClient(RESULT, RESULT_CODEC, MenuModuleNetwork::receive)
                .playToServer(ACTION, ACTION_CODEC, MenuModuleNetwork::handle)
                .playToServer(RESYNC, RESYNC_CODEC, MenuModuleNetwork::handle);
    }

    public interface Message extends CustomPacketPayload {

        int containerId();

        UUID session();

        long generation();
    }

    public interface Indexed extends Message {

        int moduleIndex();
    }

    public record MenuOpenData(int containerId, UUID session, long generation, List<ModuleDescriptor> modules, SlotPlan slots) implements Message {

        public MenuOpenData {
            validate(containerId, session, generation, 0, 0);
            modules = ModuleDescriptor.validate(modules);
            Objects.requireNonNull(slots);
        }

        @Override
        public Type<MenuOpenData> type() {
            return OPEN;
        }

        public boolean matches(Indexed message) {
            return containerId == message.containerId() && session.equals(message.session()) && generation == message.generation() && message.moduleIndex() >= 0 && message.moduleIndex() < modules.size();
        }
    }

    public record ModuleStateUpdate(int containerId, UUID session, long generation, int moduleIndex,
                                    long revision, boolean fullSnapshot, byte[] payload)
            implements Indexed {

        public ModuleStateUpdate {
            validate(containerId, session, generation, moduleIndex, revision);
            payload = copy(payload, MAX_STATE_BYTES);
        }

        @Override
        public byte[] payload() {
            return payload.clone();
        }

        @Override
        public Type<ModuleStateUpdate> type() {
            return STATE;
        }
    }

    public record ModuleActionRequest(int containerId, UUID session, long generation, int moduleIndex,
                                      int actionId, long expectedRevision, long sequence, byte[] payload)
            implements Indexed {

        public ModuleActionRequest {
            validate(containerId, session, generation, moduleIndex, expectedRevision);
            if (actionId < 0 || actionId > 65535 || sequence < 1) {
                throw new IllegalArgumentException("Invalid module action");
            }
            payload = copy(payload, MAX_ACTION_BYTES);
        }

        @Override
        public byte[] payload() {
            return payload.clone();
        }

        @Override
        public Type<ModuleActionRequest> type() {
            return ACTION;
        }
    }

    public record ModuleActionResult(int containerId, UUID session, long generation, int moduleIndex,
                                     long sequence, ResultCode code, long revision, byte[] receipt)
            implements Indexed {

        public ModuleActionResult {
            validate(containerId, session, generation, moduleIndex, revision);
            if (sequence < 1 || code == null) {
                throw new IllegalArgumentException("Invalid module result");
            }
            receipt = copy(receipt, MAX_ACTION_BYTES);
        }

        @Override
        public byte[] receipt() {
            return receipt.clone();
        }

        @Override
        public Type<ModuleActionResult> type() {
            return RESULT;
        }
    }

    public record ModuleResyncRequest(int containerId, UUID session, long generation, int moduleIndex,
                                      long lastKnownRevision)
            implements Indexed {

        public ModuleResyncRequest {
            validate(containerId, session, generation, moduleIndex, lastKnownRevision);
        }

        @Override
        public Type<ModuleResyncRequest> type() {
            return RESYNC;
        }
    }

    private static void validate(int id, UUID session, long generation, int index, long revision) {
        if (id < 0 || id > 255 || session == null || generation < 0 || index < 0 || index >= ModuleDescriptor.MAX_MODULES || revision < 0) {
            throw new IllegalArgumentException("Invalid module message");
        }
    }

    private static byte[] copy(byte[] payload, int limit) {
        if (payload.length > limit) {
            throw new IllegalArgumentException("Module message too large");
        }
        return payload.clone();
    }

    public static final StreamCodec<FriendlyByteBuf, MenuOpenData> OPEN_CODEC = StreamCodec.of(MenuModulePayloads::writeOpen, MenuModulePayloads::readOpen);
    public static final StreamCodec<FriendlyByteBuf, ModuleStateUpdate> STATE_CODEC = StreamCodec.of((b, p) -> {
        writeHeader(b, p);
        b.writeVarLong(p.revision);
        b.writeBoolean(p.fullSnapshot);
        b.writeByteArray(p.payload);
    }, b -> new ModuleStateUpdate(b.readVarInt(), b.readUUID(), b.readVarLong(), b.readVarInt(), b.readVarLong(), b.readBoolean(), readBytes(b, MAX_STATE_BYTES)));
    public static final StreamCodec<FriendlyByteBuf, ModuleActionRequest> ACTION_CODEC = StreamCodec.of((b, p) -> {
        writeHeader(b, p);
        b.writeVarInt(p.actionId);
        b.writeVarLong(p.expectedRevision);
        b.writeVarLong(p.sequence);
        b.writeByteArray(p.payload);
    }, b -> new ModuleActionRequest(b.readVarInt(), b.readUUID(), b.readVarLong(), b.readVarInt(), b.readVarInt(), b.readVarLong(), b.readVarLong(), readBytes(b, MAX_ACTION_BYTES)));
    public static final StreamCodec<FriendlyByteBuf, ModuleActionResult> RESULT_CODEC = StreamCodec.of((b, p) -> {
        writeHeader(b, p);
        b.writeVarLong(p.sequence);
        b.writeEnum(p.code);
        b.writeVarLong(p.revision);
        b.writeByteArray(p.receipt);
    }, b -> new ModuleActionResult(b.readVarInt(), b.readUUID(), b.readVarLong(), b.readVarInt(), b.readVarLong(), readEnum(b, ResultCode.values()), b.readVarLong(), readBytes(b, MAX_ACTION_BYTES)));
    public static final StreamCodec<FriendlyByteBuf, ModuleResyncRequest> RESYNC_CODEC = StreamCodec.of((b, p) -> {
        writeHeader(b, p);
        b.writeVarLong(p.lastKnownRevision);
    }, b -> new ModuleResyncRequest(b.readVarInt(), b.readUUID(), b.readVarLong(), b.readVarInt(), b.readVarLong()));

    private static void writeHeader(FriendlyByteBuf buffer, Indexed message) {
        buffer.writeVarInt(message.containerId());
        buffer.writeUUID(message.session());
        buffer.writeVarLong(message.generation());
        buffer.writeVarInt(message.moduleIndex());
    }

    private static int bounded(FriendlyByteBuf buffer, int max) {
        int count = buffer.readVarInt();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException("Invalid module length or index");
        }
        return count;
    }

    private static <T> T readEnum(FriendlyByteBuf buffer, T[] values) {
        return values[bounded(buffer, values.length - 1)];
    }

    private static byte[] readBytes(FriendlyByteBuf buffer, int max) {
        byte[] bytes = new byte[bounded(buffer, max)];
        buffer.readBytes(bytes);
        return bytes;
    }

    private static void writeOpen(FriendlyByteBuf buffer, MenuOpenData open) {
        buffer.writeVarInt(open.containerId());
        buffer.writeUUID(open.session());
        buffer.writeVarLong(open.generation());
        buffer.writeVarInt(open.modules().size());
        for (var descriptor : open.modules()) {
            buffer.writeUtf(descriptor.typeId().toString(), ModuleDescriptor.MAX_TYPE_LENGTH);
            buffer.writeUtf(descriptor.instanceId(), ModuleDescriptor.MAX_NAME_LENGTH);
            buffer.writeVarInt(descriptor.moduleIndex());
            buffer.writeVarInt(descriptor.moduleVersion());
        }
        buffer.writeVarInt(open.slots().segments().size());
        for (var segment : open.slots().segments()) {
            buffer.writeVarInt(segment.start());
            buffer.writeVarInt(segment.end());
            buffer.writeEnum(segment.semantic());
            buffer.writeVarInt(segment.writableEnd());
            buffer.writeVarInt(segment.quickMove().start());
            buffer.writeVarInt(segment.quickMove().end());
            buffer.writeBoolean(segment.quickMove().reverse());
        }
    }

    private static MenuOpenData readOpen(FriendlyByteBuf buffer) {
        int container = buffer.readVarInt();
        var session = buffer.readUUID();
        long generation = buffer.readVarLong();
        int count = bounded(buffer, ModuleDescriptor.MAX_MODULES);
        var descriptors = new ArrayList<ModuleDescriptor>(count);
        for (int i = 0; i < count; i++) {
            descriptors.add(new ModuleDescriptor(ResourceLocation.parse(buffer.readUtf(ModuleDescriptor.MAX_TYPE_LENGTH)),
                    buffer.readUtf(ModuleDescriptor.MAX_NAME_LENGTH), buffer.readVarInt(), buffer.readVarInt()));
        }
        int size = bounded(buffer, SlotPlan.MAX_SEGMENTS);
        var segments = new ArrayList<SlotPlan.Segment>(size);
        for (int i = 0; i < size; i++) {
            segments.add(new SlotPlan.Segment(buffer.readVarInt(), buffer.readVarInt(), readEnum(buffer, SlotSemantic.values()),
                    buffer.readVarInt(), new SlotPlan.Route(buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean())));
        }
        return new MenuOpenData(container, session, generation, descriptors, new SlotPlan(segments));
    }
}
