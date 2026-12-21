package com.lw.modularmachine.network.catalog;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import io.netty.handler.codec.DecoderException;

class MachineJeiPayloadsTest {
  private static final ResourceLocation ID = ResourceLocation.parse("test:catalog");

  private static MachineJeiPayloads.Snapshot snapshot(String key) {
    return new MachineJeiPayloads.Snapshot(1, 1, ID, key, 0, 0, 0, 0, List.of(), List.of());
  }

  @Test
  void catalogKeepsTheEntireTranslationKeyAndRejectsOversizedPackets() {
    var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    try {
      for (int length : new int[]{1, 511, 512}) {
        var packet = snapshot("机".repeat(length));
        MachineJeiPayloads.CODEC.encode(buffer, packet);
        assertEquals(packet, MachineJeiPayloads.CODEC.decode(buffer));
        assertEquals(0, buffer.readableBytes());
      }
      String invalid = "a".repeat(513);
      assertThrows(IllegalArgumentException.class, () -> snapshot(invalid));
      buffer.writeVarLong(1);
      buffer.writeVarInt(1);
      buffer.writeResourceLocation(ID);
      buffer.writeUtf(invalid);
      var failure = assertThrows(
          DecoderException.class,
          () -> MachineJeiPayloads.CODEC.decode(buffer));
      for (String expected : List.of(ID.toString(), "$.translation_key", "513", "512")) {
        assertTrue(failure.getMessage().contains(expected), failure.getMessage());
      }
    } finally {
      buffer.release();
    }
  }
}
