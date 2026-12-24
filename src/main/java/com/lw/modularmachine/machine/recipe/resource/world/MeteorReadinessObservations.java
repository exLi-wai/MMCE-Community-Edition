package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/** Main-thread observations of each candidate hatch and its target column. */
@EventBusSubscriber(modid = "mmcece")
public final class MeteorReadinessObservations implements AutoCloseable {

    private static final Map<ServerLevel, Map<Long, Map<Long, Set<MeteorReadinessObservations>>>> WATCHED = new WeakHashMap<>();
    private final ServerLevel level;
    private final long chunk;
    private final long column;
    private final int minimumY;
    private final WeakReference<Runnable> observer;
    private boolean closed;

    private MeteorReadinessObservations(ServerLevel level, BlockPos origin, Runnable observer) {
        this.level = level;
        chunk = ChunkPos.asLong(origin.getX() >> 4, origin.getZ() >> 4);
        column = ChunkPos.asLong(origin.getX(), origin.getZ());
        minimumY = origin.getY();
        this.observer = new WeakReference<>(Objects.requireNonNull(observer, "observer"));
    }

    public static MeteorReadinessObservations watch(ServerLevel level, BlockPos origin, Runnable observer) {
        ServerThreadGuard.require(level, "Meteor column observation");
        var watch = new MeteorReadinessObservations(level, origin, observer);
        WATCHED.computeIfAbsent(level, ignored -> new HashMap<>())
                .computeIfAbsent(watch.chunk, ignored -> new HashMap<>())
                .computeIfAbsent(watch.column, ignored -> Collections.newSetFromMap(new WeakHashMap<>()))
                .add(watch);
        return watch;
    }

    /** Called after actual LevelChunk state writes; unrelated columns only probe the indexes. */
    public static void blockChanged(ServerLevel level, BlockPos position) {
        var chunks = WATCHED.get(level);
        var columns = chunks == null ? null : chunks.get(ChunkPos.asLong(position.getX() >> 4, position.getZ() >> 4));
        var watches = columns == null ? null : columns.get(ChunkPos.asLong(position.getX(), position.getZ()));
        if (watches != null) {
            for (var watch : List.copyOf(watches)) {
                if (position.getY() >= watch.minimumY) {
                    watch.changed();
                }
            }
        }
    }

    /** Unloaded candidate addresses have no hatch callback; keep their reload observable. */
    private static void chunkChanged(ChunkEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            var chunks = WATCHED.get(level);
            var columns = chunks == null ? null : chunks.get(event.getChunk().getPos().toLong());
            if (columns != null) {
                for (var watches : List.copyOf(columns.values())) {
                    List.copyOf(watches).forEach(MeteorReadinessObservations::changed);
                }
            }
        }
    }

    @SubscribeEvent
    public static void chunkLoaded(ChunkEvent.Load event) {
        chunkChanged(event);
    }

    @SubscribeEvent
    public static void chunkUnloaded(ChunkEvent.Unload event) {
        chunkChanged(event);
    }

    @SubscribeEvent
    public static void levelUnloaded(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            var chunks = WATCHED.remove(level);
            if (chunks != null) {
                for (var columns : chunks.values()) {
                    for (var watches : columns.values()) {
                        for (var watch : List.copyOf(watches)) {
                            watch.changed();
                            watch.closed = true;
                        }
                    }
                }
            }
        }
    }

    private void changed() {
        var callback = observer.get();
        if (!closed && callback != null) {
            callback.run();
        } else {
            close();
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        var chunks = WATCHED.get(level);
        var columns = chunks == null ? null : chunks.get(chunk);
        var watches = columns == null ? null : columns.get(column);
        if (watches != null) {
            watches.remove(this);
            if (watches.isEmpty()) {
                columns.remove(column);
            }
            if (columns.isEmpty()) {
                chunks.remove(chunk);
            }
            if (chunks.isEmpty()) {
                WATCHED.remove(level);
            }
        }
    }
}
