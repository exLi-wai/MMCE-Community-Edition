package com.lw.modularmachine.client.preview.render;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Catalog-only index of the batches affected by each distinct candidate count. */
final class PreviewTransitions {

    // Bound storage even for extremely sparse layouts with many different candidate counts.
    private static final int MAX_PERIODS = 16;
    static final PreviewTransitions DIRECT = new PreviewTransitions(null);
    private final Map<Integer, BitSet> periods;

    private PreviewTransitions(Map<Integer, BitSet> periods) {
        this.periods = periods;
    }

    static PreviewTransitions index(PreviewRenderScene scene, Runnable checkpoint) {
        var periods = new LinkedHashMap<Integer, BitSet>();
        int i = 0;
        for (var entry : scene.animated()) {
            if ((i++ & 511) == 0) {
                checkpoint.run();
            }
            var batches = periods.computeIfAbsent(entry.states().size(), ignored -> new BitSet());
            if (periods.size() > MAX_PERIODS) {
                return DIRECT;
            }
            markNeighbors(scene, entry.position(), batches);
        }
        return new PreviewTransitions(periods);
    }

    long retainedBytes() {
        if (periods == null) {
            return 0;
        }

        return periods.values().stream().mapToLong(bits -> 160L + bits.size() / 8L).sum();
    }

    List<Integer> phase(int step) {
        if (periods == null) {
            return List.of(step);
        }
        if (periods.isEmpty()) {
            return List.of();
        }
        return periods.keySet().stream().map(count -> Math.floorMod(step, count)).toList();
    }

    void markChanged(PreviewRenderScene scene, int previous, int step, BitSet changed) {
        if (periods != null) {
            for (var group : periods.entrySet()) {
                int count = group.getKey();
                if (Math.floorMod(previous, count) != Math.floorMod(step, count)) {
                    changed.or(group.getValue());
                }
            }
            return;
        }
        for (var entry : scene.animated()) {
            int count = entry.states().size();
            if (Math.floorMod(previous, count) != Math.floorMod(step, count)) {
                markNeighbors(scene, entry.position(), changed);
            }
        }
    }

    // Connected faces also depend on diagonal neighbors across section boundaries.
    private static void markNeighbors(PreviewRenderScene scene, BlockPos position, BitSet changed) {
        int maxX = neighborSection(position.getX(), 1);
        int maxY = neighborSection(position.getY(), 1);
        int maxZ = neighborSection(position.getZ(), 1);
        for (int x = neighborSection(position.getX(), -1); x <= maxX; x++) {
            for (int y = neighborSection(position.getY(), -1); y <= maxY; y++) {
                for (int z = neighborSection(position.getZ(), -1); z <= maxZ; z++) {
                    for (var section : scene.atSection(SectionPos.of(x, y, z))) {
                        changed.set(Math.toIntExact(section.key()));
                    }
                }
            }
        }
    }

    private static int neighborSection(int coordinate, int offset) {
        return (int) (((long) coordinate + offset) >> SectionPos.SECTION_BITS);
    }
}
