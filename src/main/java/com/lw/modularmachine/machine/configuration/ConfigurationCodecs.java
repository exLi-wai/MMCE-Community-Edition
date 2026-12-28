package com.lw.modularmachine.machine.configuration;

import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.PrimitiveCodec;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** Internal immutable dispatch table shared by both sides. Registration order has no wire meaning. */
public final class ConfigurationCodecs {

    // Codec.INT narrows before validation, e.g. 4294967296 would become zero.
    public static final Codec<Integer> INTEGER = new PrimitiveCodec<>() {

        @Override
        public <T> DataResult<Integer> read(DynamicOps<T> ops, T input) {
            return ops.getNumberValue(input).flatMap(number -> {
                try {
                    return DataResult.success(ExactIntegers.intValueExact(number, "configuration", Integer.MIN_VALUE));
                } catch (IllegalArgumentException invalid) {
                    return DataResult.error(invalid::getMessage);
                }
            });
        }

        @Override
        public <T> T write(DynamicOps<T> ops, Integer value) {
            return ops.createInt(value);
        }
    };

    private static final int VERSION = 5;
    private static final int WIRE_VERSION = 6;
    private final Map<ResourceLocation, ConfigurationType<?>> types;
    private final Codec<ConfigurationSnapshot> codec;
    private final StreamCodec<FriendlyByteBuf, ConfigurationSnapshot> streamCodec = StreamCodec.of(this::write, this::read);

    public ConfigurationCodecs(ConfigurationType<?>... entries) {
        var index = new HashMap<ResourceLocation, ConfigurationType<?>>();
        for (var type : entries) {
            if (index.putIfAbsent(type.id(), type) != null) {
                throw new IllegalArgumentException("Duplicate configuration type " + type.id());
            }
        }
        types = Map.copyOf(index);
        Codec<ConfigurationType<?>> ids = ResourceLocation.CODEC.flatXmap(
                id -> types.containsKey(id) ? DataResult.success(types.get(id)) : DataResult.error(() -> "Unknown configuration " + id),
                type -> types.get(type.id()) == type ? DataResult.success(type.id()) : DataResult.error(() -> "Unregistered configuration " + type.id()));
        var payload = ids.<ConfigurationData>dispatchMap("type", ConfigurationData::type, type -> type.codec().fieldOf("data"));
        var collection = payload.codec().listOf(1, ConfigurationSnapshot.MAX_ENTRIES).comapFlatMap(values -> {
            try {
                return DataResult.success(new ConfigurationSnapshot(values));
            } catch (IllegalArgumentException invalid) {
                return DataResult.<ConfigurationSnapshot>error(invalid::getMessage);
            }
        }, ConfigurationSnapshot::entries);
        var snapshot = Codec.mapPair(intRange(VERSION, VERSION).fieldOf("version"), collection.fieldOf("entries"))
                .xmap(Pair::getSecond, value -> Pair.of(VERSION, value)).codec();
        // ItemStack.parse accepts partial results. Never expose a subset of the card or its nested lists.
        codec = Codec.of(snapshot, new Decoder<>() {

            @Override
            public <T> DataResult<Pair<ConfigurationSnapshot, T>> decode(DynamicOps<T> ops, T input) {
                var result = snapshot.decode(ops, input);
                if (result instanceof DataResult.Error<?> error) {
                    return DataResult.error(error.messageSupplier(), error.lifecycle());
                }
                return result;
            }
        });
    }

    public static Codec<Integer> intRange(int minimum, int maximum) {
        return INTEGER.validate(value -> value >= minimum && value <= maximum ? DataResult.success(value) : DataResult.error(() -> "Configuration value outside range"));
    }

    public Codec<ConfigurationSnapshot> codec() {
        return codec;
    }

    public StreamCodec<FriendlyByteBuf, ConfigurationSnapshot> streamCodec() {
        return streamCodec;
    }

    public long wireBytes(ConfigurationSnapshot snapshot) {
        long bytes = VarInt.getByteSize(WIRE_VERSION) + VarInt.getByteSize(snapshot.entries().size());
        for (var data : snapshot.entries()) {
            bytes = Math.addExact(bytes, wireBytes(data, data.payloadBytes()));
        }
        return bytes;
    }

    private long wireBytes(ConfigurationData data, long size) {
        var type = data.type();
        if (types.get(type.id()) != type || !type.valueClass().isInstance(data) || size < 0) {
            throw new IllegalArgumentException("Invalid configuration " + type.id());
        }
        int id = type.id().toString().length();
        // Keep oversized estimates representable so preflight can reject them before allocation.
        long overhead = VarInt.getByteSize(id) + id + VarInt.getByteSize((int) Math.min(size, Integer.MAX_VALUE));
        return Math.addExact(size, overhead);
    }

    private void write(FriendlyByteBuf buffer, ConfigurationSnapshot snapshot) {
        long length = wireBytes(snapshot);
        if (length > Integer.MAX_VALUE - buffer.writerIndex()) {
            throw new IllegalArgumentException("Configuration too large");
        }
        buffer.writeVarInt(WIRE_VERSION);
        buffer.writeVarInt(snapshot.entries().size());
        for (var data : snapshot.entries()) {
            buffer.writeResourceLocation(data.type().id());
            int size = Math.toIntExact(data.payloadBytes());
            buffer.writeVarInt(size);
            int start = buffer.writerIndex();
            data.type().encode(buffer, data);
            if (buffer.writerIndex() - start != size) {
                throw new IllegalArgumentException("Incorrect configuration size");
            }
        }
    }

    private ConfigurationSnapshot read(FriendlyByteBuf buffer) {
        int start = buffer.readerIndex();
        if (buffer.readVarInt() != WIRE_VERSION) {
            throw new IllegalArgumentException("Unsupported configuration wire version");
        }
        int count = buffer.readVarInt();
        if (count < 1 || count > ConfigurationSnapshot.MAX_ENTRIES || count > buffer.readableBytes() / 3) {
            throw new IllegalArgumentException("Invalid configuration count");
        }
        var entries = new ArrayList<ConfigurationData>(count);
        var seen = new HashSet<ResourceLocation>();
        for (int i = 0; i < count; i++) {
            var id = buffer.readResourceLocation();
            var type = types.get(id);
            if (type == null || !seen.add(id)) {
                throw new IllegalArgumentException("Unknown or duplicate configuration " + id);
            }
            int length = buffer.readVarInt();
            if (length < 0 || length > buffer.readableBytes()) {
                throw new IllegalArgumentException("Invalid configuration size");
            }
            var body = new FriendlyByteBuf(buffer.readSlice(length));
            var data = type.streamCodec().decode(body);
            if (body.isReadable() || data.type() != type || data.payloadBytes() != length) {
                throw new IllegalArgumentException("Invalid configuration payload");
            }
            entries.add(data);
        }
        var snapshot = new ConfigurationSnapshot(entries);
        if (buffer.readerIndex() - start != wireBytes(snapshot)) {
            throw new IllegalArgumentException("Invalid configuration framing");
        }
        return snapshot;
    }
}
