package com.lw.modularmachine.network.upgrade;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * The menu owns one ordered transfer. The complete status is never a network
 * packet.
 */
public final class UpgradeBusPages {
  // Leave room for the transfer header and the platform payload ID.
  private static final int PAGE_BYTES = 512 * 1024;
  public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec
      .of(UpgradeBusPages::write, UpgradeBusPages::read);

  private UpgradeBusPages() {
  }

  public static final class Page implements CustomPacketPayload {
    private final int containerId;
    private final BlockPos position;
    private final long sequence;
    private final int offset;
    private final int total;
    private final byte[] data;

    private Page(int containerId, BlockPos position, long sequence, int offset, int total, byte[] data) {
      this.containerId = containerId;
      this.position = position;
      this.sequence = sequence;
      this.offset = offset;
      this.total = total;
      this.data = data;
    }

    @Override
    public Type<Page> type() {
      return UpgradeBusPayloads.TYPE;
    }
  }

  public static void send(UpgradeBusPayloads.Status status, long sequence, RegistryAccess registries, Consumer<Page> sink) {
    var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
    try {
      UpgradeBusPayloads.CODEC.encode(buffer, status);
      int total = buffer.readableBytes();
      while (buffer.isReadable()) {
        int offset = buffer.readerIndex();
        byte[] data = new byte[Math.min(PAGE_BYTES, buffer.readableBytes())];
        buffer.readBytes(data);
        sink.accept(new Page(status.containerId(), status.position(), sequence, offset, total, data));
      }
    } finally {
      buffer.release();
    }
  }

  private static void write(RegistryFriendlyByteBuf buffer, Page page) {
    buffer.writeVarInt(page.containerId);
    buffer.writeBlockPos(page.position);
    buffer.writeVarLong(page.sequence);
    buffer.writeVarInt(page.offset);
    buffer.writeVarInt(page.total);
    buffer.writeBytes(page.data);
  }

  private static Page read(RegistryFriendlyByteBuf buffer) {
    int container = buffer.readVarInt();
    var position = buffer.readBlockPos();
    long sequence = buffer.readVarLong();
    int offset = buffer.readVarInt();
    int total = buffer.readVarInt();
    if (container < 0
        || sequence <= 0
        || offset < 0
        || offset >= total
        || offset % PAGE_BYTES != 0
        || buffer.readableBytes() != Math.min(PAGE_BYTES, total - offset)) {
      throw new IllegalArgumentException("Invalid upgrade status page");
    }
    byte[] data = new byte[buffer.readableBytes()];
    buffer.readBytes(data);
    return new Page(container, position, sequence, offset, total, data);
  }

  public static final class Receiver {
    private final List<byte[]> parts = new ArrayList<>();
    private long sequence;
    private int total;
    private int received;

    public UpgradeBusPayloads.Status accept(Page page, int container, BlockPos position, RegistryAccess registries) {
      if (page.containerId != container || !page.position.equals(position) || page.sequence < sequence) {
        return null;
      }
      if (page.sequence > sequence) {
        clear();
        sequence = page.sequence;
        total = page.total;
      }
      if (page.total != total || page.offset != received) {
        clear();
        return null;
      }
      // Retain only bytes actually received. Never allocate from an advertised total.
      parts.add(page.data);
      received += page.data.length;
      if (received < total) {
        return null;
      }
      var buffer = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(parts.toArray(byte[][]::new)), registries);
      try {
        var status = UpgradeBusPayloads.CODEC.decode(buffer);
        if (status.containerId() != container || !status.position().equals(position)) {
          throw new IllegalArgumentException("Upgrade status does not match its menu");
        }
        return status;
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
