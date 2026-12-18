package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import java.util.List;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FactoryStatusPayloadTest {
  private static final ResourceLocation MACHINE = ResourceLocation.fromNamespaceAndPath("mmcece", "test_machine");

  @Test
  void acceptsEmptyAndRunningRunSummaries() {
    var idle = thread("idle", new UUID(0, 0), "", 0, 0);
    var running = thread("running", UUID.randomUUID(), "RUNNING", 3, 10);
    var payload = new MachinePayloads.FactoryStatusPayload(
        MachinePayloads.PROTOCOL_VERSION,
        new BlockPos(4, 5, 6),
        MACHINE,
        1,
        true,
        "CONFIRMED",
        "NONE",
        0,
        0,
        List.of(idle, running));

    var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    try {
      FactoryPayloadCodec.writeFactoryStatus(buffer, payload);
      assertEquals(payload, FactoryPayloadCodec.readFactoryStatus(buffer));
      assertEquals(0, buffer.readableBytes());
    } finally {
      buffer.release();
    }
    assertEquals(2, payload.threads().size());
    assertEquals(3, payload.threads().get(1).progress());
  }

  @Test
  void rejectsProgressOutsideDuration() {
    assertThrows(IllegalArgumentException.class, () -> thread("broken", UUID.randomUUID(), "RUNNING", 11, 10));
  }

  @Test
  void acceptsIntSizedParallelLimit() {
    var thread = new MachinePayloads.FactoryStatusThread(
        "wide",
        MACHINE,
        null,
        true,
        0,
        Integer.MAX_VALUE,
        Long.MAX_VALUE,
        new Display(1, 0, 0),
        new Display(1, 0, 0),
        new Display(1, 0, 0),
        "IDLE",
        "NONE",
        0,
        new UUID(0, 0),
        "",
        0,
        0,
        "");
    assertEquals(Integer.MAX_VALUE, thread.parallelLimit());
    assertEquals(Long.MAX_VALUE, thread.upgradeRevision());
  }

  private static MachinePayloads.FactoryStatusThread thread(String id, UUID runId, String runState, int progress, int duration) {
    return new MachinePayloads.FactoryStatusThread(
        id,
        MACHINE,
        null,
        true,
        0,
        1,
        0,
        new Display(1, 0, 0),
        new Display(21474836, 49, 0),
        new Display(1, 7, 301),
        "RUNNING",
        "NONE",
        0,
        runId,
        runState,
        progress,
        duration,
        "");
  }
}
