package com.lw.modularmachine.client.preview.render;

import com.mojang.blaze3d.systems.RenderSystem;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Short-lived, render-thread ownership transfer for completed catalog meshes. */
final class PreviewMeshRetention {

    private static final long TTL_NANOS = 15_000_000_000L;
    private static final long BYTE_LIMIT = 64L << 20;
    private static final int ENTRY_LIMIT = 4;
    private static final long PAGE_OVERHEAD_BYTES = 128;
    private static final long MESH_OVERHEAD_BYTES = 64;
    private static final LinkedHashMap<Key, Value> IDLE = new LinkedHashMap<>();
    private static long bytes;
    private static volatile boolean retained;

    private PreviewMeshRetention() {}

    private record Key(WeakReference<PreparedPreview> prepared, int identity, PreviewBlockView.Source source, int layer, List<Integer> phase) {

        Key(PreparedPreview prepared, PreviewBlockView.Source source, int layer, List<Integer> phase) {
            this(new WeakReference<>(prepared), System.identityHashCode(prepared), source, layer, List.copyOf(phase));
        }

        boolean matches(PreparedPreview value, PreviewBlockView.Source view, int shownLayer, List<Integer> shownPhase) {
            return prepared.get() == value && source == view && layer == shownLayer && phase.equals(shownPhase);
        }
    }

    record Value(Map<Long, SectionMeshCache.Mesh> meshes, long gpuBytes, long weight, long idleSince) {}

    static boolean put(PreparedPreview prepared, PreviewBlockView.Source source, int layer, List<Integer> phase, Map<Long, SectionMeshCache.Mesh> meshes, long gpuBytes, long now) {
        long weight = estimatedIdleBytes(meshes, gpuBytes);
        if (!source.catalog() || meshes.isEmpty() || weight > BYTE_LIMIT) {
            return false;
        }
        checkThread();
        putOnRenderThread(new Key(prepared, source, layer, phase), new Value(Map.copyOf(meshes), gpuBytes, weight, now));

        return true;
    }

    static long estimatedIdleBytes(Map<Long, SectionMeshCache.Mesh> meshes, long gpuBytes) {
        long weight = Math.max(0, gpuBytes);
        weight = add(weight, MESH_OVERHEAD_BYTES * meshes.size());
        for (var mesh : meshes.values()) {
            weight = add(weight, PAGE_OVERHEAD_BYTES * mesh.pages().size());
            for (var page : mesh.pages()) {
                weight = add(weight, (long) page.vertices.length * Integer.BYTES);
                weight = add(weight, (long) page.centers.length * Float.BYTES);
                if (page.translucent) {
                    // The sortable index data remains on the CPU alongside the uploaded index buffer.
                    weight = add(weight, page.vertices.length);
                }
            }
        }
        return weight;
    }

    private static long add(long left, long right) {
        if (right <= 0) {
            return left;
        }
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static void putOnRenderThread(Key key, Value value) {
        expire(System.nanoTime());
        var old = find(key);
        if (old != null) {
            var previous = IDLE.remove(old);
            bytes -= previous.weight();
            previous.meshes().values().forEach(SectionMeshCache.Mesh::close);
        }
        IDLE.put(key, value);
        bytes += value.weight();
        trim();
        retained = !IDLE.isEmpty();
    }

    static Value take(PreparedPreview prepared, PreviewBlockView.Source source, int layer, List<Integer> phase, long now) {
        if (IDLE.isEmpty()) {
            return null;
        }
        checkThread();
        expire(now);
        var key = find(prepared, source, layer, phase);
        if (key == null) {
            return null;
        }
        var value = IDLE.remove(key);
        bytes -= value.weight();
        retained = !IDLE.isEmpty();
        return value;
    }

    static void pulse(long now) {
        checkThreadOrSchedule(() -> expire(now));
    }

    static void clear() {
        if (retained) {
            checkThreadOrSchedule(PreviewMeshRetention::clearOnRenderThread);
        }
    }

    private static void clearOnRenderThread() {
        IDLE.values().forEach(value -> value.meshes().values().forEach(SectionMeshCache.Mesh::close));
        IDLE.clear();
        bytes = 0;
        retained = false;
    }

    private static Key find(PreparedPreview prepared, PreviewBlockView.Source source, int layer, List<Integer> phase) {
        for (var key : IDLE.keySet()) {
            if (key.identity() == System.identityHashCode(prepared) && key.matches(prepared, source, layer, phase)) {
                return key;
            }
        }
        return null;
    }

    private static Key find(Key target) {
        var prepared = target.prepared().get();
        return prepared == null ? null : find(prepared, target.source(), target.layer(), target.phase());
    }

    private static void expire(long now) {
        var iterator = IDLE.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey().prepared().get() == null || now - entry.getValue().idleSince() >= TTL_NANOS) {
                entry.getValue().meshes().values().forEach(SectionMeshCache.Mesh::close);
                bytes -= entry.getValue().weight();
                iterator.remove();
            }
        }
        retained = !IDLE.isEmpty();
    }

    private static void trim() {
        while (IDLE.size() > ENTRY_LIMIT || bytes > BYTE_LIMIT) {
            var first = IDLE.entrySet().iterator().next();
            first.getValue().meshes().values().forEach(SectionMeshCache.Mesh::close);
            bytes -= first.getValue().weight();
            IDLE.remove(first.getKey());
        }
    }

    private static void checkThread() {
        if (!RenderSystem.isOnRenderThread()) {
            throw new IllegalStateException("Preview mesh ownership is render-thread confined");
        }
    }

    private static void checkThreadOrSchedule(Runnable task) {
        if (RenderSystem.isOnRenderThread()) {
            task.run();
        } else {
            RenderSystem.recordRenderCall(task::run);
        }
    }
}
