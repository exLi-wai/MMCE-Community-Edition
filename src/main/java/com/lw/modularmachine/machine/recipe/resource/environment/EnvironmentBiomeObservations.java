package com.lw.modularmachine.machine.recipe.resource.environment;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.WeakHashMap;

/** Section-local biome replacement observations; callbacks never access a world. */
@EventBusSubscriber(modid = "mmcece")
public final class EnvironmentBiomeObservations implements AutoCloseable {

    private static final Object LOCK = new Object();
    private static final WeakHashMap<LevelChunkSection, Set<EnvironmentBiomeObservations>> WATCHED = new WeakHashMap<>();
    private final Set<LevelChunkSection> sections = Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile boolean current = true;
    private boolean closed;

    public void watch(LevelChunkSection section) {
        synchronized (LOCK) {
            if (!closed && current && sections.add(section)) {
                WATCHED.computeIfAbsent(section, ignored -> Collections.newSetFromMap(new WeakHashMap<>())).add(this);
            }
        }
    }

    public boolean current() {
        return current;
    }

    /** Observe every section vanilla's fuzzy selection may read, without loading. */
    public boolean watch(ServerLevel level, BlockPos position) {
        return inspectSections(level, position, this) && current();
    }

    /** READY proofs must apply the same no-load gate before querying a biome. */
    static boolean loaded(ServerLevel level, BlockPos position) {
        return inspectSections(level, position, null);
    }

    private static boolean inspectSections(ServerLevel level, BlockPos position, EnvironmentBiomeObservations observer) {
        int x = (position.getX() - 2) >> 2;
        int y = (position.getY() - 2) >> 2;
        int z = (position.getZ() - 2) >> 2;
        boolean loaded = true;
        for (int corner = 0; corner < 8; corner++) {
            int qx = x + ((corner & 4) == 0 ? 0 : 1);
            int qy = y + ((corner & 2) == 0 ? 0 : 1);
            int qz = z + ((corner & 1) == 0 ? 0 : 1);
            var chunk = level.getChunkSource().getChunkNow(qx >> 2, qz >> 2);
            if (chunk == null) {
                loaded = false;
            } else if (observer != null) {
                int blockY = Math.clamp(qy << 2, chunk.getMinBuildHeight(), chunk.getMaxBuildHeight() - 1);
                observer.watch(chunk.getSection(chunk.getSectionIndex(blockY)));
            }
        }
        return loaded;
    }

    /** A neighboring source chunk can unload while its hatch chunk stays live. */
    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel) {
            for (var section : event.getChunk().getSections()) {
                changed(section);
            }
        }
    }

    /** Invoked after the actual section biome container is replaced. */
    public static void changed(LevelChunkSection section) {
        synchronized (LOCK) {
            var observers = WATCHED.remove(section);
            if (observers != null) {
                for (var observer : observers) {
                    observer.current = false;
                }
            }
        }
    }

    @Override
    public void close() {
        synchronized (LOCK) {
            if (closed) {
                return;
            }
            closed = true;
            for (var section : sections) {
                var observers = WATCHED.get(section);
                if (observers != null) {
                    observers.remove(this);
                    if (observers.isEmpty()) {
                        WATCHED.remove(section);
                    }
                }
            }
            sections.clear();
        }
    }

    int watchedSections() {
        synchronized (LOCK) {
            return sections.size();
        }
    }
}
