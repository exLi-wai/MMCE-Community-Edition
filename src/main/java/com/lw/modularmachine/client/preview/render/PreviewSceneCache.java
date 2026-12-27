package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;
import com.lw.modularmachine.client.preview.model.PreviewState;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Internal client-thread owner of shared catalog work and idle CPU scenes. Never owns a view or GPU object. */
public final class PreviewSceneCache {

    private static final long IDLE_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final int IDLE_LIMIT = 4;
    private static final int PENDING_LIMIT = 16;
    private static final long CAPTURE_NANOS = 500_000L;
    private static final PreviewSceneCache INSTANCE = new PreviewSceneCache(PreviewMeshData::submitWork, System::nanoTime, 64L << 20);

    record Key(
               long generation,
               long resources,
               ResourceLocation id,
               MachinePreviewDefinition definition,
               int color,
               List<Integer> lengths) {}

    static final class Entry {

        final Key key;
        final MachinePreviewDefinition.Layout source;
        int viewers, details;
        long idleSince;
        PreviewPreparation work;
        PreparedPreview result;
        boolean failed;

        Entry(Key key, MachinePreviewDefinition.Layout source) {
            this.key = key;
            this.source = source;
        }
    }

    private final PreviewPreparation.Queue queue;
    private final LongSupplier clock;
    private final long byteLimit;
    private final Map<BlockState, PreviewState> states = new IdentityHashMap<>();
    private final Map<Key, Entry> entries = new HashMap<>();
    private final LinkedHashMap<Key, Entry> idle = new LinkedHashMap<>();
    private final LinkedHashSet<Entry> pending = new LinkedHashSet<>();
    private final LinkedHashMap<Key, Long> warnings = new LinkedHashMap<>();
    private Entry running;
    private PreviewPreparation retiring;
    private long resources;
    private long bytes;
    private boolean gavePriority, immediateUsed;

    PreviewSceneCache(PreviewPreparation.Queue queue, LongSupplier clock, long byteLimit) {
        this.queue = queue;
        this.clock = clock;
        this.byteLimit = byteLimit;
    }

    public static PreviewRequest details(ClientMachineCatalog.Machine machine, MachinePreviewDefinition.Layout source) {
        return INSTANCE.request(machine, source, true);
    }

    static PreviewRequest thumbnail(ClientMachineCatalog.Machine machine) {
        return INSTANCE.request(machine, machine.preview().minimum(), false);
    }

    PreviewRequest request(ClientMachineCatalog.Machine machine, MachinePreviewDefinition.Layout source, boolean details) {
        var key = new Key(ClientMachineCatalog.generation(), resources, machine.id(), source.definition(), machine.color(), source.lengthVector());
        return new PreviewRequest(this, key, source, details);
    }

    boolean current(Key key) {
        var machine = ClientMachineCatalog.machines().get(key.id());
        return key.resources() == resources && key.generation() == ClientMachineCatalog.generation() && machine != null && machine.preview() == key.definition() && machine.color() == key.color();
    }

    static boolean canRetainMeshes(PreparedPreview result) {
        return INSTANCE.owns(result);
    }

    boolean owns(PreparedPreview result) {
        for (var entry : entries.values()) {
            if (entry.result == result && current(entry.key)) {
                return true;
            }
        }
        return false;
    }

    Entry acquire(Key key, MachinePreviewDefinition.Layout source, boolean details) {
        expire(clock.getAsLong());
        var entry = entries.get(key);
        if (entry == null) {
            if (pending.size() >= PENDING_LIMIT) {
                cancelUnobserved();
                if (pending.size() >= PENDING_LIMIT) {
                    // Only the visible owner keeps the unadmitted request. A later poll retries it.
                    return null;
                }
            }
            entry = new Entry(key, source);
            entries.put(key, entry);
            pending.add(entry);
        }
        idle.remove(key);
        entry.viewers++;
        if (details) {
            entry.details++;
        }
        if (entry.result == null && running == null) {
            advance();
        }
        return entry;
    }

    void release(Entry entry, boolean details) {
        if (entry == null || entries.get(entry.key) != entry) {
            return;
        }
        if (details) {
            entry.details--;
        }
        if (--entry.viewers != 0) {
            return;
        }
        if (entry.result != null) {
            entry.idleSince = clock.getAsLong();
            idle.put(entry.key, entry);
            trim();
        } else if (details) {
            cancel(entry);
        }
        // A closing thumbnail may be handed to the details screen in this same screen transition.
    }

    private void cancelUnobserved() {
        var iterator = pending.iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.viewers == 0) {
                iterator.remove();
                discard(entry);
            }
        }
    }

    private void cancel(Entry entry) {
        pending.remove(entry);
        discard(entry);
    }

    private void discard(Entry entry) {
        entries.remove(entry.key, entry);
        if (entry == running) {
            entry.work.cancel();
            retiring = entry.work;
            running = null;
        }
        entry.work = null;
    }

    private Entry next() {
        Entry first = null;
        for (var entry : pending) {
            if (entry.viewers == 0) {
                continue;
            }
            if (first == null) {
                first = entry;
            }
            if (gavePriority || first.details > 0) {
                break;
            }
            if (entry.details > 0) {
                gavePriority = true;
                return entry;
            }
        }
        gavePriority = false;
        return first;
    }

    /** One pass, even on worker saturation. A cancelled worker keeps the single preparation slot until it exits. */
    private void advance() {
        if (retiring != null && retiring.running()) {
            return;
        }
        retiring = null;
        if (running == null) {
            running = next();
            if (running == null) {
                return;
            }
            running.work = new PreviewPreparation(running.source, running.key.color(), !immediateUsed);
            immediateUsed = true;
        }
        var entry = running;
        if (entry.viewers == 0) {
            return;
        }
        try {
            var complete = entry.work.advance(queue, states, System.nanoTime() + CAPTURE_NANOS);
            if (running != entry || !current(entry.key) || entries.get(entry.key) != entry) {
                cancel(entry);
                return;
            }
            if (complete == null) {
                return;
            }
            entry.result = complete;
            entry.work = null;
            pending.remove(entry);
            running = null;
            bytes += complete.retainedBytes();
            trim();
        } catch (RuntimeException failure) {
            if (running == entry) {
                entry.failed = true;
                cancel(entry);
                warn(entry.key, failure);
            }
        }
    }

    private void warn(Key key, RuntimeException failure) {
        long now = clock.getAsLong();
        var previous = warnings.get(key);
        if (previous == null || now - previous >= IDLE_NANOS) {
            warnings.put(key, now);
            if (warnings.size() > 32) {
                warnings.pollFirstEntry();
            }
            ModularMachine.LOGGER.warn("Cannot prepare preview {} at {} (generation {})", key.id(), key.lengths(), key.generation(), failure);
        }
    }

    private void trim() {
        while (!idle.isEmpty() && (idle.size() > IDLE_LIMIT || bytes > byteLimit)) {
            evictOldest();
        }
    }

    private void expire(long now) {
        while (!idle.isEmpty() && now - idle.firstEntry().getValue().idleSince >= IDLE_NANOS) {
            evictOldest();
        }
    }

    private void evictOldest() {
        var entry = idle.pollFirstEntry().getValue();
        entries.remove(entry.key, entry);
        bytes -= entry.result.retainedBytes();
        entry.result = null;
    }

    void pulse() {
        immediateUsed = false;
        if (this == INSTANCE) {
            PreviewMeshRetention.pulse(System.nanoTime());
        }
        if (!pending.isEmpty()) {
            cancelUnobserved();
            advance();
        } else if (retiring != null && !retiring.running()) {
            retiring = null;
        }
        if (!idle.isEmpty()) {
            expire(clock.getAsLong());
        }
    }

    void clear() {
        PreviewMeshRetention.clear();
        if (running != null) {
            cancel(running);
        }
        for (var entry : entries.values()) {
            entry.result = null;
        }
        entries.clear();
        pending.clear();
        idle.clear();
        states.clear();
        warnings.clear();
        bytes = 0;
        gavePriority = false;
        immediateUsed = false;
    }

    public static void catalogChanged() {
        INSTANCE.clear();
    }

    void invalidateResources() {
        resources++;
        clear();
    }

    public static void reload() {
        INSTANCE.invalidateResources();
    }

    public static void update() {
        INSTANCE.pulse();
    }
}
