package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.registry.ConfigurationTypes;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryStatusPayloadTest {

    private static final ResourceLocation MACHINE = ResourceLocation.fromNamespaceAndPath("mmcece", "test_machine");

    @Test
    void acceptsEmptyAndRunningRunSummaries() {
        var idle = thread("idle", new UUID(0, 0), "", 0, 0);
        var running = thread("running", UUID.randomUUID(), "RUNNING", 3, 10, new Display(276, 80, 0));
        var huge = thread("huge", new UUID(0, 0), "", 0, 0, new Display(1, 7, 301));
        var payload = new MachinePayloads.FactoryStatusPayload(
                MachinePayloads.FACTORY_STATUS_VERSION,
                new BlockPos(4, 5, 6),
                MACHINE,
                1L,
                1,
                true,
                true,
                "CONFIRMED",
                "NONE",
                0,
                0,
                new ParallelCapacity.Allowance(3, 5),
                3,
                List.of(idle, running, huge));

        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            FactoryPayloadCodec.writeFactoryStatus(buffer, payload);
            assertEquals(payload, FactoryPayloadCodec.readFactoryStatus(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
        assertEquals(7, idle.parallelIntent());
        assertEquals(4, idle.parallelLimit());
        assertEquals(5, payload.allowance().limit(idle.parallelLimit(), idle.parallelIntent()));
        assertEquals(2, payload.allowance().limit(idle.parallelLimit(), 2));
        assertEquals(1, payload.allowance().limit(idle.parallelLimit(), 1));
        assertEquals(1, ParallelCapacity.Allowance.SINGLE.limit(1, Integer.MAX_VALUE));
        assertEquals(0, ParallelCapacity.Allowance.UNAVAILABLE.limit(1, Integer.MAX_VALUE));
        assertEquals(0, payload.allowance().limit(0));
        assertEquals(3, payload.threads().size());
        assertEquals(3, payload.threads().get(1).progress());
    }

    @Test
    void copiedFactoryAndMultiPageMenuKeepTheLastThread() {
        var channels = IntStream.range(0, 513)
                .mapToObj(i -> new FactoryThreadPreset.Thread("channel_" + i, null, true, 0, 7)).toList();
        var card = ConfigurationSnapshot.of(new FactoryThreadConfigurationData(MACHINE, new FactoryThreadPreset(channels)));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            ConfigurationTypes.CARD.streamCodec().encode(buffer, card);
            assertEquals(card, ConfigurationTypes.CARD.streamCodec().decode(buffer));
            var rows = IntStream.range(0, 18000).mapToObj(i -> thread("t_" + i, new UUID(0, 0), "", 0, 0)).toList();
            var status = new MachinePayloads.FactoryStatusPayload(
                    MachinePayloads.FACTORY_STATUS_VERSION,
                    BlockPos.ZERO,
                    MACHINE,
                    1L,
                    rows.size() - 1,
                    true,
                    false,
                    "CONFIRMED",
                    "NONE",
                    0,
                    0,
                    ParallelCapacity.Allowance.SINGLE,
                    rows.size(),
                    rows);
            var pages = new ArrayList<SnapshotPages.Part>();
            SnapshotPages.send(
                    status,
                    MachinePayloads.FACTORY_STATUS_CODEC,
                    1,
                    RegistryAccess.EMPTY,
                    FactoryStatusSync.PAGE_BYTES,
                    pages::add);
            assertTrue(pages.size() > 2);
            var receiver = new SnapshotPages.Receiver<>(MachinePayloads.FACTORY_STATUS_CODEC);
            for (int i = 0; i < pages.size(); i++) {
                buffer.clear();
                MachinePayloads.FACTORY_PAGE_CODEC
                        .encode(buffer, new MachinePayloads.FactoryStatusPage(4, UUID.randomUUID(), BlockPos.ZERO, pages.get(i)));
                var page = MachinePayloads.FACTORY_PAGE_CODEC.decode(buffer);
                var result = receiver.accept(page.part(), RegistryAccess.EMPTY);
                if (i == pages.size() - 1) {
                    assertEquals(status, result);
                } else {
                    assertNull(result);
                }
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsUnsupportedFactoryStatusVersion() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buffer.writeVarInt(MachinePayloads.FACTORY_STATUS_VERSION + 1);
            assertThrows(IllegalArgumentException.class, () -> FactoryPayloadCodec.readFactoryStatus(buffer));
        } finally {
            buffer.release();
        }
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
                7,
                Integer.MAX_VALUE,
                true,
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
                0);
        assertEquals(Integer.MAX_VALUE, thread.parallelLimit());
        assertEquals(Long.MAX_VALUE, thread.upgradeRevision());
    }

    private static MachinePayloads.FactoryStatusThread thread(String id, UUID runId, String runState, int progress, int duration) {
        return thread(id, runId, runState, progress, duration, new Display(1, 0, 0));
    }

    private static MachinePayloads.FactoryStatusThread thread(String id, UUID runId, String runState, int progress, int duration, Display speed) {
        return new MachinePayloads.FactoryStatusThread(
                id,
                MACHINE,
                null,
                true,
                0,
                7,
                4,
                true,
                0,
                speed,
                new Display(21474836, 49, 0),
                new Display(1, 7, 301),
                "RUNNING",
                "NONE",
                0,
                runId,
                runState,
                progress,
                duration);
    }
}
