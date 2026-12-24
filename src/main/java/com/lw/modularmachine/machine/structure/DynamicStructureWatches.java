package com.lw.modularmachine.machine.structure;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2BooleanLinkedOpenHashMap;

import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongConsumer;

/**
 * Main-thread dependency index. Store only the segment IDs watching each probe.
 */
final class DynamicStructureWatches {

    private static final class Segment {

        final Object2BooleanLinkedOpenHashMap<BlockPos> positions = new Object2BooleanLinkedOpenHashMap<>();
        final Long2IntMap chunks = new Long2IntOpenHashMap();
    }

    private final Map<Integer, Segment> segments = new HashMap<>();
    private final Map<BlockPos, IntSet> positions = new HashMap<>();
    private final Map<BlockPos, IntSet> contents = new HashMap<>();
    private final Long2IntMap sections = new Long2IntOpenHashMap();
    private final Long2ObjectOpenHashMap<IntSet> chunks = new Long2ObjectOpenHashMap<>();
    private final BitSet cleaning = new BitSet();

    LongSet sections() {
        return sections.keySet();
    }

    LongSet chunks() {
        return chunks.keySet();
    }

    IntSet affected(BlockPos position, boolean contentChange) {
        return (contentChange ? contents : positions).getOrDefault(position, IntSets.EMPTY_SET);
    }

    IntSet affectedChunk(long chunk) {
        return chunks.getOrDefault(chunk, IntSets.EMPTY_SET);
    }

    private static IntSet include(IntSet ids, int index) {
        if (ids == null)
            return IntSets.singleton(index);
        if (!ids.contains(index)) {
            if (ids.size() == 1)
                ids = new IntOpenHashSet(ids);
            ids.add(index);
        }
        return ids;
    }

    void add(int index, BlockPos position, boolean watchesContents) {
        var segment = segments.computeIfAbsent(index, ignored -> new Segment());
        var pos = position.immutable();
        if (!segment.positions.containsKey(pos)) {
            segment.positions.put(pos, watchesContents);
            long section = SectionPos.asLong(pos);
            long chunk = chunk(section);
            if (!positions.containsKey(pos)) {
                sections.mergeInt(section, 1, Integer::sum);
            }
            positions.put(pos, include(positions.get(pos), index));
            segment.chunks.mergeInt(chunk, 1, Integer::sum);
            chunks.put(chunk, include(chunks.get(chunk), index));
        }
        if (watchesContents) {
            segment.positions.put(pos, true);
            contents.put(pos, include(contents.get(pos), index));
        }
    }

    void invalidate(BitSet affected) {
        if (!affected.isEmpty()) {
            int first = affected.nextSetBit(0);
            cleaningIndex = cleaning.isEmpty() ? first : Math.min(cleaningIndex, first);
            cleaning.or(affected);
        }
    }

    private int cleaningIndex;

    boolean ready() {
        return cleaning.isEmpty();
    }

    /**
     * Retire old probes before restarting a segment; clean segments stay
     * subscribed.
     */
    int advanceCleanup(int budget, LongConsumer removeSection, LongConsumer removeChunk) {
        int used = 0;
        while (used < budget && !cleaning.isEmpty()) {
            int index = cleaning.nextSetBit(cleaningIndex);
            var segment = segments.get(index);
            if (segment == null || segment.positions.isEmpty()) {
                segments.remove(index);
                cleaning.clear(index);
                cleaningIndex = index + 1;
                used++;
                continue;
            }
            var iterator = segment.positions.object2BooleanEntrySet().iterator();
            while (used < budget && iterator.hasNext()) {
                var entry = iterator.next();
                var pos = entry.getKey();
                long section = SectionPos.asLong(pos);
                long chunk = chunk(section);
                if (removeWatch(positions, pos, index)) {
                    int remaining = sections.get(section) - 1;
                    if (remaining == 0) {
                        sections.remove(section);
                        removeSection.accept(section);
                    } else {
                        sections.put(section, remaining);
                    }
                }
                if (entry.getBooleanValue()) {
                    removeWatch(contents, pos, index);
                }
                int remaining = segment.chunks.get(chunk) - 1;
                if (remaining == 0) {
                    segment.chunks.remove(chunk);
                    if (removeWatch(chunks, chunk, index)) {
                        removeChunk.accept(chunk);
                    }
                } else {
                    segment.chunks.put(chunk, remaining);
                }
                iterator.remove();
                used++;
            }
        }
        return used;
    }

    private static <K> boolean removeWatch(Map<K, IntSet> watches, K key, int index) {
        var ids = watches.get(key);
        if (ids.size() == 1) {
            watches.remove(key);
            return true;
        }
        ids.remove(index);
        return false;
    }

    private static long chunk(long section) {
        return ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section));
    }

    void clear() {
        segments.clear();
        positions.clear();
        contents.clear();
        sections.clear();
        chunks.clear();
        cleaning.clear();
    }
}
