package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog.Machine;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Part;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Segment;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Snapshot;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class PreviewSceneCacheTest {

    private static final ResourceLocation ID = ResourceLocation.parse("test:preview");
    private final AtomicLong time = new AtomicLong();
    private final PreviewPreparationTest.Queue queue = new PreviewPreparationTest.Queue();
    private final PreviewSceneCache cache = new PreviewSceneCache(queue, time::get, 64L << 20);

    @BeforeAll
    static void bootstrap() {
        PreviewPreparationTest.bootstrap();
    }

    @AfterEach
    void clear() {
        cache.clear();
        ClientMachineCatalog.logout(null);
    }

    private static void marker(int start, int count) {
        ClientMachineCatalog.receive(new Snapshot(1, count, ID, "", 0, start, 0, 0, List.of(), List.of()));
    }

    private static Machine publish(int minimum) {
        marker(-1, 1);
        var part = new Part(BlockPos.ZERO, List.of(Blocks.STONE.defaultBlockState()));
        var x = BlockPos.ZERO.east();
        var y = BlockPos.ZERO.above();
        var segments = List.of(new Segment("a", minimum, 100000, x, x, 0, 1, 0), new Segment("b", 0, 100000, y, y, 0, 1, 0));
        ClientMachineCatalog.receive(new Snapshot(1, 1, ID, "", 123, 0, 3, 1, segments, List.of(part, part, part)));
        marker(-2, 1);
        return ClientMachineCatalog.machines().get(ID);
    }

    private PreviewRequest request(Machine machine, int a, int b) {
        return cache.request(machine, machine.preview().layout(new int[] { a, b }), true);
    }

    private PreparedPreview finish(PreviewRequest request) {
        for (int i = 0; i < 10 && request.poll() == null && !request.failed(); i++) {
            if (!queue.jobs.isEmpty()) {
                queue.run();
            }
            cache.pulse();
        }
        assertNotNull(request.poll());
        return request.poll();
    }

    @Test
    void sameLengthsCoalesceEvenAcrossHandoffAndSameTotalDoesNotCollide() {
        var machine = publish(1000);
        var thumb = cache.request(machine, machine.preview().minimum(), false);
        var second = request(machine, 1000, 0);
        assertEquals(1, queue.attempts);
        thumb.close();
        var prepared = finish(second);
        assertTrue(cache.owns(prepared));
        assertEquals(2, queue.attempts);
        try (var same = request(machine, 1000, 0)) {
            assertSame(prepared, same.poll());
            second.close();
            assertNull(second.poll());
        }
        try (var other = request(machine, 1000, 1); var shifted = request(machine, 1001, 0)) {
            var a = finish(other);
            var b = finish(shifted);
            assertNotSame(a, b);
            assertNotNull(a.scene().at(BlockPos.ZERO.above()));
            assertNull(b.scene().at(BlockPos.ZERO.above()));
        }
        try (var back = request(machine, 1000, 0)) {
            assertSame(prepared, back.poll());
            assertEquals(6, queue.attempts);
        }
        var visible = cache.request(machine, machine.preview().layout(new int[] { 1003, 0 }), false);
        visible.close();
        try (var transfer = request(machine, 1003, 0)) {
            finish(transfer);
            assertEquals(8, queue.attempts);
        }
    }

    @Test
    void staleCompletionsCannotEvictReplacementOrSurviveResourceAndCatalogChanges() {
        var machine = publish(0);
        var initial = request(machine, 0, 0);
        var initialResult = initial.poll();
        assertNotNull(initialResult);
        long generation = ClientMachineCatalog.generation();
        marker(-1, 1);
        assertTrue(initial.current());
        assertThrows(IllegalArgumentException.class, () -> marker(-2, 1));
        assertTrue(initial.current());
        assertEquals(generation, ClientMachineCatalog.generation());
        var stale = request(machine, 1000, 0);
        cache.pulse();
        queue.run();
        cache.pulse();
        assertEquals(1, queue.jobs.size());
        cache.invalidateResources();
        assertFalse(cache.owns(initialResult));
        assertFalse(initial.current());
        assertNull(initial.poll());
        var replacement = request(machine, 1000, 0);
        stale.close();
        var accepted = finish(replacement);
        assertSame(accepted, replacement.poll());
        var changed = publish(0);
        assertNotSame(machine.preview(), changed.preview());
        assertFalse(replacement.current());
        assertNull(replacement.poll());
        assertFalse(request(machine, 1000, 0).current());
        marker(-1, 0);
        marker(-2, 0);
        assertTrue(ClientMachineCatalog.hasPublishedGeneration());
        assertTrue(ClientMachineCatalog.machines().isEmpty());
        assertFalse(request(changed, 1000, 0).current());
        ClientMachineCatalog.logout(null);
        ClientMachineCatalog.logout(null);
        assertFalse(ClientMachineCatalog.hasPublishedGeneration());
        assertNotSame(accepted, finish(request(publish(0), 1000, 0)));
    }

    @Test
    void failedPreparationCanBeRequestedAgainAfterItsFailedEntryIsRemoved() {
        marker(-1, 1);
        var part = new Part(BlockPos.ZERO, List.of(Blocks.STONE.defaultBlockState()));
        ClientMachineCatalog.receive(new Snapshot(1, 1, ID, "", 123, 0, 2, 2, List.of(), List.of(part, part)));
        marker(-2, 1);
        var machine = ClientMachineCatalog.machines().get(ID);

        var failed = cache.request(machine, machine.preview().minimum(), false);
        assertTrue(failed.failed());
        failed.close();
        cache.pulse();

        var retried = cache.request(machine, machine.preview().minimum(), false);
        assertNotSame(failed, retried);
        assertTrue(retried.failed());
        retried.close();
    }

    @Test
    void expiryAndWeightAreIndependentAndNeverTruncateAnActiveScene() {
        var machine = publish(0);
        var active = request(machine, 1000, 0);
        var retained = finish(active);
        time.addAndGet(TimeUnit.MINUTES.toNanos(3));
        cache.pulse();
        assertSame(retained, active.poll());
        active.close();
        time.addAndGet(TimeUnit.SECONDS.toNanos(59));
        try (var hit = request(machine, 1000, 0)) {
            assertSame(retained, hit.poll());
        }
        time.addAndGet(TimeUnit.SECONDS.toNanos(60));
        cache.pulse();
        try (var missed = request(machine, 1000, 0)) {
            assertNotSame(retained, finish(missed));
        }
        var tiny = new PreviewSceneCache(queue, time::get, 1);
        var one = tiny.request(machine, machine.preview().minimum(), true);
        var two = tiny.request(machine, machine.preview().minimum(), false);
        var large = one.poll();
        assertNotNull(large);
        one.close();
        assertSame(large, two.poll());
        two.close();
        tiny.pulse();
        assertNotSame(large, tiny.request(machine, machine.preview().minimum(), true).poll());
        tiny.clear();
    }

    @Test
    void fourIdleResultsUseMostRecentReleaseOrder() {
        var machine = publish(0);
        var results = new ArrayList<PreparedPreview>();
        for (int i : new int[] { 1000, 1001, 1002, 1003, 1000, 1004 }) {
            try (var open = request(machine, i, 0)) {
                results.add(finish(open));
            }
        }
        assertSame(results.getFirst(), results.get(4));
        try (var first = request(machine, 1000, 0); var second = request(machine, 1001, 0)) {
            assertSame(results.getFirst(), first.poll());
            assertNull(second.poll());
            assertNotSame(results.get(1), finish(second));
        }
    }

    @Test
    void cancellationWhileBusyAndDuringWorkReleasesSlotAndAllowsRetry() {
        var machine = publish(0);
        queue.busy = true;
        var stale = request(machine, 1500, 0);
        var other = request(machine, 1500, 0);
        assertEquals(1, queue.attempts);
        stale.close();
        cache.pulse();
        assertEquals(2, queue.attempts);
        queue.busy = false;
        cache.pulse();
        other.close();
        assertEquals(1, queue.jobs.size());
        var again = request(machine, 1500, 0);
        assertEquals(1, queue.jobs.size());
        var accepted = finish(again);
        assertNull(stale.poll());
        assertNull(other.poll());
        assertEquals(1501, accepted.layout().blocks());
        assertSame(accepted, again.poll());
    }

    @Test
    void fullWaitingSetRetriesAfterOffscreenConsumersLeaveAndPrioritizesDetailsFairly() {
        var machine = publish(0);
        queue.busy = true;
        var waiting = new ArrayList<PreviewRequest>();
        for (int i = 0; i < 25; i++) {
            waiting.add(cache.request(machine, machine.preview().layout(new int[] { 1000 + i, 0 }), false));
        }
        var details = request(machine, 2000, 0);
        assertNull(details.poll());
        assertEquals(1, queue.attempts);
        waiting.subList(2, 25).forEach(PreviewRequest::close);
        assertNull(details.poll());
        var next = request(machine, 2001, 0);
        queue.busy = false;
        finish(waiting.getFirst());
        finish(details);
        assertNull(waiting.get(1).poll());
        finish(waiting.get(1));
        assertNull(next.poll());
        finish(next);
    }
}
