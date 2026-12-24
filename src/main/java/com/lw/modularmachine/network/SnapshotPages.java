package com.lw.modularmachine.network;

import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

import io.netty.buffer.Unpooled;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Internal ordered clientbound transfers. Each menu or tooltip owns one
 * receiver.
 */
public final class SnapshotPages {

    private static final int PAGE_BYTES = 512 * 1024;

    private SnapshotPages() {}

    public static final class Part {

        private final long sequence;
        private final int offset;
        private final int total;
        private final byte[] data;

        private Part(long sequence, int offset, int total, byte[] data) {
            this.sequence = sequence;
            this.offset = offset;
            this.total = total;
            this.data = data;
        }

        public long sequence() {
            return sequence;
        }
    }

    public static <T> void send(T snapshot, StreamCodec<RegistryFriendlyByteBuf, T> codec, long sequence, RegistryAccess registries, Consumer<Part> sink) {
        send(snapshot, codec, sequence, registries, PAGE_BYTES, sink);
    }

    public static <T> void send(T snapshot, StreamCodec<RegistryFriendlyByteBuf, T> codec, long sequence, RegistryAccess registries, int pageBytes, Consumer<Part> sink) {
        if (pageBytes < 1 || pageBytes > PAGE_BYTES) {
            throw new IllegalArgumentException("Invalid page budget");
        }
        if (sequence <= 0) {
            throw new IllegalArgumentException("Invalid snapshot sequence");
        }
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            codec.encode(buffer, snapshot);
            int total = buffer.readableBytes();
            while (buffer.isReadable()) {
                int offset = buffer.readerIndex();
                byte[] data = new byte[Math.min(pageBytes, buffer.readableBytes())];
                buffer.readBytes(data);
                sink.accept(new Part(sequence, offset, total, data));
            }
        } finally {
            buffer.release();
        }
    }

    public static void write(RegistryFriendlyByteBuf buffer, Part part) {
        buffer.writeVarLong(part.sequence);
        buffer.writeVarInt(part.offset);
        buffer.writeVarInt(part.total);
        buffer.writeBytes(part.data);
    }

    public static Part read(RegistryFriendlyByteBuf buffer) {
        return read(buffer, PAGE_BYTES);
    }

    public static Part read(RegistryFriendlyByteBuf buffer, int pageBytes) {
        long sequence = buffer.readVarLong();
        int offset = buffer.readVarInt();
        int total = buffer.readVarInt();
        if (sequence <= 0 || offset < 0 || offset >= total || pageBytes < 1 || pageBytes > PAGE_BYTES || offset % pageBytes != 0 || buffer.readableBytes() != Math.min(pageBytes, total - offset)) {
            throw new IllegalArgumentException("Invalid snapshot page");
        }
        byte[] data = new byte[buffer.readableBytes()];
        buffer.readBytes(data);
        return new Part(sequence, offset, total, data);
    }

    public static final class Receiver<T> {

        private final StreamCodec<RegistryFriendlyByteBuf, T> codec;
        private final List<byte[]> parts = new ArrayList<>();
        private long sequence;
        private int total;
        private int received;

        public Receiver(StreamCodec<RegistryFriendlyByteBuf, T> codec) {
            this.codec = codec;
        }

        public T accept(Part part, RegistryAccess registries) {
            if (part.sequence < sequence) {
                return null;
            }
            if (part.sequence > sequence) {
                clear();
                sequence = part.sequence;
                total = part.total;
            }
            if (part.total != total || part.offset != received) {
                clear();
                return null;
            }
            // Never reserve storage from the advertised total.
            parts.add(part.data);
            received += part.data.length;
            if (received < total) {
                return null;
            }
            var buffer = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(parts.toArray(byte[][]::new)), registries);
            try {
                T value = codec.decode(buffer);
                if (buffer.isReadable()) {
                    throw new IllegalArgumentException("Trailing snapshot bytes");
                }
                return value;
            } finally {
                buffer.release();
                clear();
            }
        }

        public void clear() {
            parts.clear();
            total = 0;
            received = 0;
        }
    }
}
