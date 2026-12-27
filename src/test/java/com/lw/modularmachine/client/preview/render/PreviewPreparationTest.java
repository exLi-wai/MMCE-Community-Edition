package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;
import com.lw.modularmachine.client.preview.model.PreviewState;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Part;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Segment;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class PreviewPreparationTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    static final class Queue implements PreviewPreparation.Queue {

        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        int attempts;
        boolean busy;

        @Override
        public <T> CompletableFuture<T> submit(Supplier<T> task) {
            attempts++;
            return busy ? null : CompletableFuture.supplyAsync(task, jobs::addLast);
        }

        void run() {
            jobs.removeFirst().run();
        }
    }

    static MachinePreviewDefinition definition() {
        var part = new Part(BlockPos.ZERO, List.of(Blocks.STONE.defaultBlockState(), Blocks.GLASS.defaultBlockState()));
        var step = BlockPos.ZERO.east();
        var segment = new Segment("body", 0, 100000, step, step, 0, 1, 0);
        return new MachinePreviewDefinition(List.of(part, part), 1, List.of(segment));
    }

    @Test
    void queueBackpressureAndCaptureBudgetNeverFallBackToCallingThread() {
        var queue = new Queue();
        var states = new IdentityHashMap<BlockState, PreviewState>();
        var preparation = new PreviewPreparation(definition().layout(new int[] { 99999 }), 3, true);
        queue.busy = true;
        assertNull(preparation.advance(queue, states, Long.MAX_VALUE));
        assertEquals(1, queue.attempts);
        assertFalse(preparation.running());
        assertTrue(states.isEmpty());
        queue.busy = false;
        assertNull(preparation.advance(queue, states, Long.MAX_VALUE));
        assertTrue(preparation.running());
        assertNull(preparation.advance(queue, states, Long.MAX_VALUE));
        assertEquals(2, queue.attempts);
        queue.run();
        assertNull(preparation.advance(queue, states, Long.MIN_VALUE));
        assertTrue(states.isEmpty());
        queue.busy = true;
        assertNull(preparation.advance(queue, states, Long.MAX_VALUE));
        assertEquals(2, states.size());
        assertEquals(3, queue.attempts);
        queue.busy = false;
        assertNull(preparation.advance(queue, states, Long.MAX_VALUE));
        assertTrue(preparation.running());
        states.clear();
        queue.run();
        var result = preparation.advance(queue, states, Long.MAX_VALUE);
        assertEquals(100000, result.layout().blocks());
        assertEquals(99999, result.scene().indexAt(new BlockPos(99999, 0, 0)));
        assertSame(result.layout().scene().entries().getFirst(), result.scene().at(BlockPos.ZERO));
        assertTrue(queue.jobs.isEmpty());
    }

    @Test
    void smallLayoutAndWorkerPublishIdenticalResults() {
        var source = definition().layout(new int[] { 31 });
        var queue = new Queue();
        var known = new IdentityHashMap<BlockState, PreviewState>();
        var direct = new PreviewPreparation(source, 1, true).advance(queue, known, Long.MAX_VALUE);
        assertEquals(0, queue.attempts);
        var deferred = new PreviewPreparation(source, 1, false);
        assertNull(deferred.advance(queue, known, Long.MAX_VALUE));
        queue.run();
        assertNull(deferred.advance(queue, known, Long.MAX_VALUE));
        queue.run();
        var result = deferred.advance(queue, known, Long.MAX_VALUE);
        assertEquals(direct.layout().scene(), result.layout().scene());
        assertEquals(direct.scene().sections(), result.scene().sections());
        assertEquals(direct.layout().layers(), result.layout().layers());
    }

    @Test
    void cancelledBeforeEitherWorkerStartsAndInvalidLayoutCannotBePublished() {
        var queue = new Queue();
        var known = new IdentityHashMap<BlockState, PreviewState>();
        for (int phase = 0; phase <= 1; phase++) {
            var job = new PreviewPreparation(definition().minimum(), 1, false);
            assertNull(job.advance(queue, known, Long.MAX_VALUE));
            if (phase == 1) {
                queue.run();
                assertNull(job.advance(queue, known, Long.MAX_VALUE));
            }
            job.cancel();
            queue.run();
            assertThrows(CancellationException.class, () -> job.advance(queue, known, Long.MAX_VALUE));
            assertFalse(job.running());
        }
        var part = new Part(BlockPos.ZERO, List.of(Blocks.STONE.defaultBlockState()));
        var duplicate = new MachinePreviewDefinition(List.of(part, part), 2, List.of());
        var invalid = new PreviewPreparation(duplicate.minimum(), 0, false);
        invalid.advance(queue, known, Long.MAX_VALUE);
        queue.run();
        invalid.advance(queue, known, Long.MAX_VALUE);
        queue.run();
        var error = assertThrows(CompletionException.class, () -> invalid.advance(queue, known, Long.MAX_VALUE));
        assertInstanceOf(IllegalArgumentException.class, error.getCause());
    }
}
