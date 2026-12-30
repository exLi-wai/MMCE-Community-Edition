package com.lw.modularmachine.menu.module;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.codec.StreamDecoder;
import net.minecraft.network.codec.StreamEncoder;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Registration is shared, while every handler closes over exactly one server menu. */
public final class ModuleCodecRegistry {

    public static final int MAX_STATE_BYTES = 8192;
    public static final int MAX_ACTION_BYTES = 1024;
    private final Map<ResourceLocation, Type<?, ?>> types = new HashMap<>();

    public ModuleCodecRegistry() {}

    public ModuleCodecRegistry(ModuleCodecRegistry shared) {
        types.putAll(shared.types);
    }

    public <S extends UiBindingSource, A> Type<S, A> register(ResourceLocation id, int version,
                                                              StreamCodec<FriendlyByteBuf, S> state, Map<Integer, StreamCodec<FriendlyByteBuf, A>> actions) {
        var type = new Type<>(id, version, state, actions);
        if (types.putIfAbsent(id, type) != null) {
            throw new IllegalArgumentException("Duplicate module type " + id);
        }
        return type;
    }

    public Type<?, ?> require(ModuleDescriptor descriptor) {
        var type = types.get(descriptor.typeId());
        if (type == null || type.version != descriptor.moduleVersion()) {
            throw new IllegalArgumentException("Unsupported module " + descriptor);
        }
        return type;
    }

    public static final class Type<S extends UiBindingSource, A> {

        private final ResourceLocation id;
        private final int version;
        private final StreamCodec<FriendlyByteBuf, S> state;
        private final Map<Integer, StreamCodec<FriendlyByteBuf, A>> actions;

        private Type(ResourceLocation id, int version, StreamCodec<FriendlyByteBuf, S> state,
                     Map<Integer, StreamCodec<FriendlyByteBuf, A>> actions) {
            if (version < 1 || actions.keySet().stream().anyMatch(key -> key < 0 || key > 65535)) {
                throw new IllegalArgumentException("Invalid module registration");
            }
            this.id = Objects.requireNonNull(id);
            this.version = version;
            this.state = Objects.requireNonNull(state);
            this.actions = Map.copyOf(actions);
        }

        public ModuleDescriptor descriptor(String name, int index) {
            return new ModuleDescriptor(id, name, index, version);
        }

        public MenuModule<S, A> bind(String name, int index, Supplier<MenuModule.Snapshot<S>> snapshot,
                                     BooleanSupplier mayEdit, BiPredicate<Long, A> handler) {
            return new MenuModule<>(descriptor(name, index), this, snapshot, mayEdit, handler);
        }

        public byte[] encodeState(S value) {
            return encode(state, value, MAX_STATE_BYTES);
        }

        public S decodeState(byte[] bytes) {
            return decode(state, bytes, MAX_STATE_BYTES);
        }

        public byte[] encodeAction(int actionId, A value) {
            return encode(action(actionId), value, MAX_ACTION_BYTES);
        }

        A decodeAction(int actionId, byte[] bytes) {
            return decode(action(actionId), bytes, MAX_ACTION_BYTES);
        }

        private StreamCodec<FriendlyByteBuf, A> action(int actionId) {
            var codec = actions.get(actionId);
            if (codec == null) {
                throw new IllegalArgumentException("Unknown module action");
            }
            return codec;
        }
    }

    static byte[] encodeDelta(MenuModule.DeltaState state, long baseRevision) {
        return encode((buffer, value) -> {
            buffer.writeVarLong(baseRevision);
            value.writeDelta(buffer);
        }, state, MAX_STATE_BYTES);
    }

    static MenuModule.DeltaState decodeDelta(MenuModule.DeltaState state, long revision, byte[] bytes) {
        return decode(buffer -> {
            if (buffer.readVarLong() != revision) {
                throw new IllegalArgumentException("Missing menu delta base");
            }
            return state.readDelta(buffer);
        }, bytes, MAX_STATE_BYTES);
    }

    private static <T> byte[] encode(StreamEncoder<FriendlyByteBuf, T> codec, T value, int limit) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer(32, limit));
        try {
            codec.encode(buffer, value);
            byte[] bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            return bytes;
        } finally {
            buffer.release();
        }
    }

    private static <T> T decode(StreamDecoder<FriendlyByteBuf, T> codec, byte[] bytes, int limit) {
        if (bytes.length > limit) {
            throw new IllegalArgumentException("Module data too large");
        }
        var buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            T value = Objects.requireNonNull(codec.decode(buffer));
            if (buffer.isReadable()) {
                throw new IllegalArgumentException("Trailing module data");
            }
            return value;
        } finally {
            buffer.release();
        }
    }
}
