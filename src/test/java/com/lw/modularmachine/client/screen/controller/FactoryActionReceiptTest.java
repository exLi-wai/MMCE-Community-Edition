package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.client.screen.controller.FactoryControllerScreen.PendingAction;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.network.machine.FactoryStatusSync;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryAction;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryActionRequest;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusPayload;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadResultPayload;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.lw.modularmachine.network.machine.MachinePayloads.FACTORY_STATUS_VERSION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryActionReceiptTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:large_factory");
    private static final ResourceLocation LOCK = ResourceLocation.parse("mmcece:iron");
    private static final BlockPos POS = new BlockPos(1, 2, 3);
    private static final UUID SESSION = new UUID(1, 2);
    private static final Display ONE = new Display(1, 0, 0);
    private static final String GUI = "gui.mmcece.factory_thread.";
    private static final String ID = "line_0";
    private final FactoryStatusSync.Receiver client = new FactoryStatusSync.Receiver();
    private long sequence;

    @Test
    void automaticCeilingLeavesTheFieldEmptyButExplicitLimitsRemainVisible() {
        assertEquals("", FactoryControllerScreen.parallelText(Integer.MAX_VALUE));
        assertEquals("1", FactoryControllerScreen.parallelText(1));
        assertEquals("2", FactoryControllerScreen.parallelText(2));
    }

    @Test
    void firstRowCanBeConfirmedBeforeItsNextSweepEvenAtLowTps() {
        int count = 90000;
        for (int i = 0; i < count; i += 512) {
            var rows = IntStream.range(i, Math.min(i + 512, count)).mapToObj(n -> row("line_" + n, 4, true, null, 1, 0))
                    .toList();
            pages(1, i == 0 ? count : -1, rows).forEach(this::receive);
        }
        assertEquals(count, client.threads().size());
        // Row zero has just been scanned. An independent reply should not need the next
        // 1024-row sweep.
        int cursor = 1024;
        int ticks = 0;
        while (cursor != 0) {
            cursor = Math.min(count, cursor + 1024) % count;
            ticks++;
        }
        assertEquals(88, ticks + 1);
        var edit = edit(FactoryAction.SET_ENABLED);
        assertEquals(GUI + "waiting", message(edit, 4000));
        assertEquals(GUI + "unconfirmed", message(edit, (ticks + 1) * 50L));
        assertEquals(GUI + "unconfirmed", message(edit, (ticks + 1) * 200L));
        assertEquals(1, edit.request().sequence());
        assertEquals(4, edit.request().expectedRevision());
        var applied = row(ID, 5, false, null, 1, 0);
        confirm(edit, ConfigurationResult.SUCCESS, applied, GUI + "applied");
        assertEquals(applied, client.thread(ID));
        assertEquals(176, sequence);
    }

    @Test
    void queuedFragmentsCannotUndoAReceiptEvenAtTheSameRevision() {
        pages(1, 3, List.of(row(ID, 4, true, null, 1, 0), row("a", 1, true, null, 1, 0), row("b", 1, true, null, 1, 0)))
                .forEach(this::receive);
        var edit = edit(FactoryAction.SET_ENABLED);
        var applied = row(ID, 5, false, null, 1, 0);
        var older = backlog(row(ID, 4, true, null, 1, 0));
        confirm(edit, ConfigurationResult.SUCCESS, applied, GUI + "applied");
        older.forEach(this::receive);
        assertEquals(applied, client.thread(ID));

        var same = edit(FactoryAction.SET_ENABLED);
        var running = row(ID, 5, false, null, 1, 8);
        var pending = backlog(row(ID, 5, false, null, 1, 2));
        confirm(same, ConfigurationResult.NO_CHANGE, running, GUI + "unchanged");
        pending.forEach(this::receive);
        assertEquals(running, client.thread(ID));
        var next = row(ID, 5, false, null, 1, 9);
        pages(1, -1, List.of(next)).forEach(this::receive);
        assertEquals(next, client.thread(ID));
    }

    @Test
    void onlyLatestRequestInThisSessionMayConfirmAndNewerRowsWin() {
        open();
        var old = edit(FactoryAction.SET_PARALLEL_LIMIT);
        var latest = edit(FactoryAction.SET_LOCKED_RECIPE);
        var changed = row(ID, 5, true, null, 3, 0);
        var wrongSession = new FactoryActionRequest(
                9,
                UUID.randomUUID(),
                1,
                POS,
                MACHINE,
                ID,
                2,
                4,
                FactoryAction.SET_LOCKED_RECIPE);
        var wrongMachine = new FactoryActionRequest(9, SESSION, 1, POS, LOCK, ID, 2, 4, FactoryAction.SET_LOCKED_RECIPE);
        client.acceptResult(result(wrongSession, ConfigurationResult.STALE, sequence, null));
        client.acceptResult(result(wrongMachine, ConfigurationResult.STALE, sequence, null));
        client.acceptResult(result(old.request(), ConfigurationResult.SUCCESS, sequence, changed));
        assertNull(client.result(old.request()));
        assertNull(client.result(latest.request()));
        assertEquals(4, client.thread(ID).revision());
        confirm(latest, ConfigurationResult.STALE, changed, GUI + "changed");
        assertEquals(3, client.thread(ID).parallelIntent());
        var retry = edit(FactoryAction.SET_LOCKED_RECIPE);
        var lock = row(ID, 6, true, LOCK, 3, 0);
        var later = row(ID, 7, false, LOCK, 3, 0);
        var delayed = result(retry.request(), ConfigurationResult.SUCCESS, sequence, lock);
        pages(1, -1, List.of(later)).forEach(this::receive);
        client.acceptResult(delayed);
        assertEquals(later, client.thread(ID));
        assertEquals(delayed, client.result(retry.request()));
    }

    @Test
    void reloadAndRecreatedNamesRetireOldReceipts() {
        open();
        var beforeReload = edit(FactoryAction.SET_ENABLED);
        pages(2, -1, List.of()).forEach(this::receive);
        client.acceptResult(result(beforeReload.request(), ConfigurationResult.STALE, 1, null));
        assertNull(client.result(beforeReload.request()));
        var beforeReplacement = edit(FactoryAction.SET_LOCKED_RECIPE);
        var rebuilt = row(ID, 12, false, null, 7, 0);
        pages(3, 1, List.of(rebuilt)).forEach(this::receive);
        client.acceptResult(
                result(beforeReplacement.request(), ConfigurationResult.SUCCESS, 2, row(ID, 5, true, LOCK, 1, 0)));
        assertNull(client.result(beforeReplacement.request()));
        assertEquals(rebuilt, client.thread(ID));
        var request = edit(FactoryAction.SET_PARALLEL_LIMIT);
        assertEquals(3, request.request().generation());
        assertEquals(3, request.request().sequence());
        assertEquals(12, request.request().expectedRevision());
        var update = row(ID, 13, false, null, 3, 0);
        confirm(request, ConfigurationResult.SUCCESS, update, GUI + "applied");
        assertEquals(update, client.thread(ID));
    }

    @Test
    void feedbackReportsBusyAndSpecificRejectionsWithoutApplyingIntent() {
        open();
        var initial = client.thread(ID);
        confirm(edit(FactoryAction.SET_PARALLEL_LIMIT), ConfigurationResult.BUSY, initial, GUI + "busy");
        confirm(
                edit(FactoryAction.SET_LOCKED_RECIPE),
                ConfigurationResult.LOCKED_RECIPE_WRONG_THREAD,
                initial,
                "commands.mmcece.factory.result.locked_recipe_wrong_thread");
        confirm(edit(FactoryAction.SET_ENABLED), ConfigurationResult.STALE, null, GUI + "changed");
        assertEquals(initial, client.thread(ID));
    }

    @Test
    void actionsAndReceiptsRoundTripLongLocksAndRejectPreviousVersions() {
        open();
        var request = edit(FactoryAction.SET_LOCKED_RECIPE).request();
        var lock = ResourceLocation.parse("m:" + "x".repeat(32765));
        var action = new FactoryThreadActionPayload(FACTORY_STATUS_VERSION, request, lock, false, 1, 0);
        var response = result(request, ConfigurationResult.SUCCESS, sequence, row(ID, 5, true, lock, 1, 0));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            MachinePayloads.FACTORY_ACTION_CODEC.encode(buffer, action);
            MachinePayloads.FACTORY_RESULT_CODEC.encode(buffer, response);
            assertEquals(action, MachinePayloads.FACTORY_ACTION_CODEC.decode(buffer));
            assertEquals(response, MachinePayloads.FACTORY_RESULT_CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
            for (int old : List.of(5, 7)) {
                buffer.writeVarInt(old);
                assertThrows(IllegalArgumentException.class, () -> MachinePayloads.FACTORY_ACTION_CODEC.decode(buffer));
                buffer.writeVarInt(old);
                assertThrows(IllegalArgumentException.class, () -> MachinePayloads.FACTORY_RESULT_CODEC.decode(buffer));
            }
        } finally {
            buffer.release();
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> result(request, ConfigurationResult.SUCCESS, sequence, client.thread(ID)));
        assertThrows(IllegalArgumentException.class, () -> result(request, ConfigurationResult.BUSY, sequence, null));
    }

    private void open() {
        pages(1, 1, List.of(row(ID, 4, true, null, 1, 0))).forEach(this::receive);
    }

    private PendingAction edit(FactoryAction action) {
        return new PendingAction(client.request(9, SESSION, ID, action), 3, 1000);
    }

    private String message(PendingAction pending, long elapsed) {
        var message = pending.message(1000 + elapsed, client.result(pending.request()));
        return ((TranslatableContents) message.getContents()).getKey();
    }

    private void confirm(PendingAction pending, ConfigurationResult code, FactoryStatusThread state, String expected) {
        var reply = result(pending.request(), code, sequence, state);
        client.acceptResult(reply);
        assertEquals(reply, client.result(pending.request()));
        assertEquals(expected, message(pending, 20000));
        var row = client.thread(ID);
        System.out.printf(
                "action=%s request=%d expected=%d result=%s through=%d revision=%d enabled=%b intent=%d lock=%s message=%s%n",
                pending.request().action(),
                pending.request().sequence(),
                pending.request().expectedRevision(),
                code,
                sequence,
                row.revision(),
                row.enabled(),
                row.parallelIntent(),
                row.lockedRecipe(),
                expected);
    }

    private static FactoryThreadResultPayload result(FactoryActionRequest request, ConfigurationResult code, long through, FactoryStatusThread state) {
        return new FactoryThreadResultPayload(FACTORY_STATUS_VERSION, request, code, through, state);
    }

    private List<SnapshotPages.Part> backlog(FactoryStatusThread old) {
        // Two large legal rows spread this change set across actual 64 KiB pages.
        var lock = ResourceLocation.parse("m:" + "x".repeat(32765));
        var parts = pages(
                1,
                -1,
                List.of(old, row("a", sequence + 1, true, lock, 1, 0), row("b", sequence + 1, true, lock, 1, 0)));
        assertTrue(parts.size() > 1);
        receive(parts.getFirst());
        return parts.subList(1, parts.size());
    }

    private List<SnapshotPages.Part> pages(long generation, int initialSize, List<FactoryStatusThread> rows) {
        var status = new FactoryStatusPayload(
                FACTORY_STATUS_VERSION,
                POS,
                MACHINE,
                generation,
                0,
                true,
                false,
                "CONFIRMED",
                "NONE",
                0,
                0,
                ParallelCapacity.Allowance.SINGLE,
                initialSize,
                rows);
        var parts = new ArrayList<SnapshotPages.Part>();
        SnapshotPages
                .send(status, MachinePayloads.FACTORY_STATUS_CODEC, ++sequence, RegistryAccess.EMPTY, 64 * 1024, parts::add);
        return parts;
    }

    private void receive(SnapshotPages.Part part) {
        client.accept(part, POS, RegistryAccess.EMPTY);
    }

    private static FactoryStatusThread row(String id, long revision, boolean enabled, ResourceLocation lock, int intent, int progress) {
        return new FactoryStatusThread(
                id,
                MACHINE,
                lock,
                enabled,
                0,
                intent,
                1,
                false,
                0,
                ONE,
                ONE,
                ONE,
                "IDLE",
                "NONE",
                revision,
                new UUID(0, progress == 0 ? 0 : 1),
                progress == 0 ? "" : "RUNNING",
                progress,
                progress == 0 ? 0 : 10);
    }
}
