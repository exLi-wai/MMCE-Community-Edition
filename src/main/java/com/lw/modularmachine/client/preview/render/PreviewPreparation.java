package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;
import com.lw.modularmachine.client.preview.model.PreviewState;

import net.minecraft.world.level.block.state.BlockState;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** One client-owned preparation. Workers only see a detached input and a cooperative stop signal. */
final class PreviewPreparation {

    @FunctionalInterface
    interface Queue {

        <T> CompletableFuture<T> submit(Supplier<T> task);
    }

    private record Input(MachinePreviewDefinition.Layout source, int color, AtomicBoolean cancelled) {

        private void checkpoint() {
            if (cancelled.get()) {
                throw new CancellationException();
            }
        }

        private List<BlockState> discover() {
            checkpoint();
            var unique = Collections.newSetFromMap(new IdentityHashMap<BlockState, Boolean>());
            int work = 0;
            for (var part : source.definition().declarations()) {
                for (var state : part.alternatives()) {
                    if ((work++ & 511) == 0) {
                        checkpoint();
                    }
                    unique.add(state);
                }
            }
            checkpoint();

            return List.copyOf(unique);
        }

        private PreparedPreview expand(Map<BlockState, PreviewState> states) {
            checkpoint();
            return PreparedPreview.build(source, color, states, this::checkpoint);
        }
    }

    private final Input input;
    private final boolean synchronous;
    private CompletableFuture<List<BlockState>> discovery;
    private List<BlockState> required;
    private final Map<BlockState, PreviewState> captured = new IdentityHashMap<>();
    private int cursor;
    private CompletableFuture<PreparedPreview> building;

    PreviewPreparation(MachinePreviewDefinition.Layout source, int color, boolean allowImmediate) {
        input = new Input(source, color, new AtomicBoolean());
        synchronous = allowImmediate && small(source);
    }

    private static boolean small(MachinePreviewDefinition.Layout source) {
        var declarations = source.definition().declarations();
        if (source.size() > 512 || declarations.size() > 512) {
            return false;
        }
        int remaining = 1024;
        for (var part : declarations) {
            remaining -= part.alternatives().size();
            if (remaining < 0 || part.alternatives().size() > 4) {
                return false;
            }
            for (var data : part.previewTags()) {
                if (!data.isEmpty()) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Null means waiting, including bounded-queue rejection. No unfinished future is joined. */
    PreparedPreview advance(Queue queue, Map<BlockState, PreviewState> known, long captureDeadline) {
        input.checkpoint();
        if (building != null) {
            if (!building.isDone()) {
                return null;
            }

            return building.join();
        }
        if (required == null) {
            if (synchronous) {
                required = input.discover();
            } else {
                if (discovery == null) {
                    discovery = queue.submit(input::discover);
                }
                if (discovery == null || !discovery.isDone()) {
                    return null;
                }
                required = discovery.join();
                discovery = null;
            }
        }
        int end = Math.min(cursor + 128, required.size());
        while (cursor < end && System.nanoTime() < captureDeadline) {
            var state = required.get(cursor++);
            captured.put(state, known.computeIfAbsent(state, PreviewState::capture));
        }
        if (cursor < required.size()) {
            return null;
        }
        // The client never mutates this table after handing it off. Do not capture the coordinator or any view.
        var snapshot = Collections.unmodifiableMap(captured);
        var request = input;
        if (synchronous) {
            return request.expand(snapshot);
        }
        building = queue.submit(() -> request.expand(snapshot));

        if (building == null || !building.isDone()) {
            return null;
        }

        return building.join();
    }

    void cancel() {
        input.cancelled().set(true);
    }

    boolean running() {
        return discovery != null && !discovery.isDone() || building != null && !building.isDone();
    }
}
