package com.lw.modularmachine.machine.structure;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import org.junit.jupiter.api.Test;

import java.util.BitSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DynamicStructureWatchesTest {

    @Test
    void slicedRetirementPreservesSharedPositionsAndContentDependenciesOfOtherSegments() {
        var watches = new DynamicStructureWatches();
        var shared = new BlockPos(1, 40, 1);
        var boundary = new BlockPos(32, 40, 1);
        watches.add(0, shared, false);
        watches.add(64, shared, true);
        watches.add(0, boundary, false);
        assertEquals(Set.of(0, 64), watches.affected(shared, false));
        assertEquals(Set.of(64), watches.affected(shared, true));
        assertEquals(Set.of(), watches.affected(boundary, true));
        var removedSections = new HashSet<Long>();
        var removedChunks = new HashSet<Long>();
        var dirty = new BitSet();
        dirty.set(0);
        watches.invalidate(dirty);
        while (!watches.ready()) {
            assertEquals(1, watches.advanceCleanup(1, removedSections::add, removedChunks::add));
        }
        assertEquals(Set.of(64), watches.affected(shared, false));
        assertEquals(Set.of(64), watches.affected(shared, true));
        assertEquals(Set.of(64), watches.affectedChunk(ChunkPos.asLong(0, 0)));
        assertEquals(Set.of(), watches.affected(boundary, false));
        assertEquals(Set.of(SectionPos.asLong(boundary)), removedSections);
        assertEquals(Set.of(ChunkPos.asLong(2, 0)), removedChunks);
        dirty.clear();
        dirty.set(64);
        watches.invalidate(dirty);
        while (!watches.ready()) {
            watches.advanceCleanup(1, removedSections::add, removedChunks::add);
        }
        assertTrue(watches.sections().isEmpty());
        assertTrue(watches.chunks().isEmpty());
        assertEquals(Set.of(), watches.affected(shared, true));
    }
}
