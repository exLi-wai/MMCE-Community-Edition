package com.lw.modularmachine.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.DirectionalPayloadHandler;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** One NeoForge transport for strongly typed machine messages. */
public final class MachineNetwork {

    private static final String TRANSPORT_VERSION = "1";
    private static final int MAX_MESSAGE_BYTES = 8 * 1024 * 1024;
    private static final CustomPacketPayload.Type<Envelope> TRANSPORT_TYPE = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath("mmcece", "machine_transport"));

    private static final ConcurrentHashMap<ResourceLocation, Binding<?>> BINDINGS = new ConcurrentHashMap<>();

    private static final StreamCodec<RegistryFriendlyByteBuf, Envelope> ENVELOPE_CODEC = StreamCodec.of(
            MachineNetwork::writeEnvelope,
            MachineNetwork::readEnvelope);

    private MachineNetwork() {}

    public enum Direction {
        CLIENTBOUND,
        SERVERBOUND
    }

    public record Entry(ResourceLocation id, Direction direction, int protocolVersion, boolean optional) {}

    /** Complete registration metadata for one logical RPC endpoint. */
    public record Endpoint<P>(Message<P> message, int protocolVersion, Direction direction, boolean optional,
                              StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                              BiConsumer<P, IPayloadContext> handler) {

        public Endpoint {
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(codec, "codec");
            Objects.requireNonNull(handler, "handler");
        }
    }

    /** A logical packet name and its Java value type. Serialization lives with registration. */
    public static final class Message<P> {

        private final Class<P> payloadType;
        private final ResourceLocation id;
        private volatile Consumer<P> clientReceiver;

        private Message(Class<P> payloadType, ResourceLocation id) {
            this.payloadType = Objects.requireNonNull(payloadType, "payloadType");
            this.id = Objects.requireNonNull(id, "id");
        }

        public Class<P> payloadType() {
            return payloadType;
        }

        public ResourceLocation id() {
            return id;
        }

        private void bindClient(Consumer<P> receiver) {
            clientReceiver = receiver;
        }

        private void dispatchClient(P payload) {
            var receiver = clientReceiver;
            if (receiver != null) {
                receiver.accept(payloadType.cast(payload));
            }
        }

        public void handleClient(P payload, IPayloadContext ignoredContext) {
            dispatchClient(payload);
        }
    }

    public static <P> Message<P> message(Class<P> payloadType, ResourceLocation id) {
        return new Message<>(payloadType, id);
    }

    public static <P> Endpoint<P> endpoint(int protocolVersion, Direction direction, boolean optional,
                                           Message<P> message,
                                           StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                           BiConsumer<P, IPayloadContext> handler) {
        return new Endpoint<>(message, protocolVersion, direction, optional, codec, handler);
    }

    public static final class Registrar {

        private final RegisterPayloadHandlersEvent event;
        private final List<Entry> entries = new ArrayList<>();
        private final Set<ResourceLocation> ids = new HashSet<>();

        public Registrar(RegisterPayloadHandlersEvent event) {
            this.event = event;
        }

        public List<Entry> entries() {
            return List.copyOf(entries);
        }

        public void add(Endpoint<?> endpoint) {
            addEndpoint(endpoint);
        }

        public void registerTransport() {
            if (event == null) {
                return;
            }
            event.registrar(TRANSPORT_VERSION).playBidirectional(TRANSPORT_TYPE, ENVELOPE_CODEC,
                    new DirectionalPayloadHandler<>(
                            (packet, context) -> dispatch(packet, Direction.CLIENTBOUND, context),
                            (packet, context) -> dispatch(packet, Direction.SERVERBOUND, context)));
        }

        private <P> void register(int protocolVersion, Message<P> message, Direction direction, boolean optional,
                                  StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                  BiConsumer<P, IPayloadContext> handler) {
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(codec, "codec");
            Objects.requireNonNull(handler, "handler");
            if (protocolVersion < 1) {
                throw new IllegalArgumentException("Message protocol version must be positive");
            }
            if (!ids.add(message.id())) {
                throw new IllegalStateException("Duplicate machine message ID: " + message.id());
            }

            var binding = new Binding<>(message, protocolVersion, direction, optional, codec, handler);
            var previous = BINDINGS.get(message.id());
            if (previous != null && previous.message.payloadType() != message.payloadType()) {
                throw new IllegalStateException("Machine message ID has conflicting Java types: " + message.id());
            }
            entries.add(new Entry(message.id(), direction, protocolVersion, optional));
            BINDINGS.put(message.id(), binding);
        }

        private <P> void addEndpoint(Endpoint<P> endpoint) {
            register(endpoint.protocolVersion(), endpoint.message(), endpoint.direction(), endpoint.optional(), endpoint.codec(), endpoint.handler());
        }
    }

    private static final class Binding<P> {

        private final Message<P> message;
        private final int protocolVersion;
        private final Direction direction;
        private final boolean optional;
        private final StreamCodec<? super RegistryFriendlyByteBuf, P> codec;
        private final BiConsumer<P, IPayloadContext> handler;

        private Binding(Message<P> message, int protocolVersion, Direction direction, boolean optional,
                        StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                        BiConsumer<P, IPayloadContext> handler) {
            this.message = message;
            this.protocolVersion = protocolVersion;
            this.direction = direction;
            this.optional = optional;
            this.codec = codec;
            this.handler = handler;
        }

        private P decode(RegistryFriendlyByteBuf buffer) {
            return codec.decode(buffer);
        }

        private void encode(RegistryFriendlyByteBuf buffer, Object value) {
            codec.encode(buffer, message.payloadType().cast(value));
        }

        private void dispatch(Object value, IPayloadContext context) {
            context.enqueueWork(() -> handler.accept(message.payloadType().cast(value), context));
        }
    }

    private static final class Envelope implements CustomPacketPayload {

        private final ResourceLocation id;
        private final String protocolVersion;
        private final boolean optional;
        private final Binding<?> binding;
        private final Object value;

        private Envelope(Binding<?> binding, Object value) {
            this.id = binding.message.id();
            this.protocolVersion = Integer.toString(binding.protocolVersion);
            this.optional = binding.optional;
            this.binding = binding;
            this.value = value;
        }

        private Envelope(ResourceLocation id, String protocolVersion, boolean optional, Binding<?> binding, Object value) {
            this.id = id;
            this.protocolVersion = protocolVersion;
            this.optional = optional;
            this.binding = binding;
            this.value = value;
        }

        @Override
        public Type<Envelope> type() {
            return TRANSPORT_TYPE;
        }
    }

    private static void writeEnvelope(RegistryFriendlyByteBuf buffer, Envelope envelope) {
        if (envelope.binding == null) {
            throw new EncoderException("Cannot send an undecoded machine message envelope");
        }

        buffer.writeResourceLocation(envelope.id);
        buffer.writeUtf(envelope.protocolVersion, 32);
        buffer.writeBoolean(envelope.optional);
        int bodyLengthIndex = buffer.writerIndex();
        buffer.writeInt(0);
        int bodyStart = buffer.writerIndex();
        envelope.binding.encode(buffer, envelope.value);
        int bodyLength = buffer.writerIndex() - bodyStart;
        if (bodyLength > MAX_MESSAGE_BYTES) {
            throw new EncoderException("Machine message exceeds maximum size of " + MAX_MESSAGE_BYTES + " bytes");
        }
        buffer.setInt(bodyLengthIndex, bodyLength);
    }

    private static Envelope readEnvelope(RegistryFriendlyByteBuf buffer) {
        ResourceLocation id = buffer.readResourceLocation();
        String protocolVersion = buffer.readUtf(32);
        boolean optional = buffer.readBoolean();
        int bodyLength = buffer.readInt();
        if (bodyLength < 0 || bodyLength > MAX_MESSAGE_BYTES || bodyLength > buffer.readableBytes()) {
            throw new DecoderException("Invalid machine message body length " + bodyLength + " for " + id);
        }

        Binding<?> binding = BINDINGS.get(id);
        if (binding == null) {
            buffer.skipBytes(bodyLength);
            return new Envelope(id, protocolVersion, optional, null, null);
        }
        if (!Integer.toString(binding.protocolVersion).equals(protocolVersion)) {
            if (optional || binding.optional) {
                buffer.skipBytes(bodyLength);
                return new Envelope(id, protocolVersion, optional || binding.optional, null, null);
            }
            throw new DecoderException("Unsupported machine message version " + protocolVersion + " for " + id + ", expected " + binding.protocolVersion);
        }

        var bodyBuffer = new RegistryFriendlyByteBuf(buffer.readRetainedSlice(bodyLength), buffer.registryAccess());
        try {
            Object value = binding.decode(bodyBuffer);
            if (bodyBuffer.isReadable()) {
                throw new DecoderException("Trailing bytes in machine message " + id);
            }
            return new Envelope(id, protocolVersion, optional, binding, value);
        } finally {
            bodyBuffer.release();
        }
    }

    private static void dispatch(Envelope envelope, Direction direction, IPayloadContext context) {
        if (envelope.binding == null) {
            if (!envelope.optional) {
                throw new DecoderException("Unknown required machine message " + envelope.id);
            }
            return;
        }
        if (envelope.binding.direction != direction) {
            throw new DecoderException("Machine message " + envelope.id + " arrived in the wrong direction");
        }
        envelope.binding.dispatch(envelope.value, context);
    }

    private static <P> Envelope envelope(Message<P> message, P payload) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(payload, "payload");
        Binding<?> binding = BINDINGS.get(message.id());
        if (binding == null) {
            throw new IllegalArgumentException("Unregistered machine message " + message.id());
        }
        if (binding.message.payloadType() != message.payloadType()) {
            throw new IllegalArgumentException("Machine message type does not match registration for " + message.id());
        }
        return new Envelope(binding, message.payloadType().cast(payload));
    }

    public static <P> void bindClient(Message<P> message, Consumer<P> receiver) {
        Objects.requireNonNull(message, "message").bindClient(Objects.requireNonNull(receiver, "receiver"));
    }

    public static void unbindClient(Message<?> message) {
        Objects.requireNonNull(message, "message").bindClient(null);
    }

    public static boolean hasTransport(ServerPlayer player) {
        // Fake players have a listener but no channel for NeoForge's negotiated payload attributes.
        return player.connection != null && player.connection.getConnection().channel() != null && player.connection.hasChannel(TRANSPORT_TYPE);
    }

    public static <P> void reply(IPayloadContext context, Message<P> message, P payload) {
        context.reply(envelope(message, payload));
    }

    public static <P> void dispatchClient(Message<P> message, P payload) {
        Objects.requireNonNull(message, "message").dispatchClient(Objects.requireNonNull(payload, "payload"));
    }

    public static <P> void sendToServer(Message<P> message, P payload) {
        PacketDistributor.sendToServer(envelope(message, payload));
    }

    public static <P> void sendToPlayer(ServerPlayer player, Message<P> message, P payload) {
        PacketDistributor.sendToPlayer(player, envelope(message, payload));
    }

    public static <P> void sendToTracking(Entity entity, Message<P> message, P payload) {
        PacketDistributor.sendToPlayersTrackingEntity(entity, envelope(message, payload));
    }

    public static <P> void sendToTrackingEntity(Entity entity, Message<P> message, P payload) {
        sendToTracking(entity, message, payload);
    }

    public static <P> void sendToTrackingChunk(ServerLevel level, ChunkPos chunk, Message<P> message, P payload) {
        PacketDistributor.sendToPlayersTrackingChunk(level, chunk, envelope(message, payload));
    }

    public static <P> void sendToTracking(ServerLevel level, BlockPos position, Message<P> message, P payload) {
        sendToTrackingChunk(level, level.getChunkAt(position).getPos(), message, payload);
    }

    public static <P> void sendToDimension(ServerLevel level, Message<P> message, P payload) {
        PacketDistributor.sendToPlayersInDimension(level, envelope(message, payload));
    }

    public static <P> void sendToAll(Message<P> message, P payload) {
        PacketDistributor.sendToAllPlayers(envelope(message, payload));
    }
}
