package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewSceneData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

import org.junit.jupiter.api.Test;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PreviewRenderSceneTest {

    @Test
    void outlineChecksResumeAcrossStaticSectionsAndRespectExhaustedBudgets() {
        var entry = new PreviewSceneData.Entry(BlockPos.ZERO, List.of(), List.of());
        var section = PreviewRenderScene.create(new PreviewSceneData(0, List.of(entry))).sections().getFirst();
        var visited = new BitSet();
        var visible = new AbstractList<PreviewRenderScene.Section>() {

            @Override
            public PreviewRenderScene.Section get(int index) {
                visited.set(index);
                return section;
            }

            @Override
            public int size() {
                return 102400;
            }
        };
        try (var outlines = new PreviewReplacementOutlines()) {
            outlines.prepare(visible, 0, System.nanoTime() - 1, 1);
            outlines.prepare(visible, 0, Long.MAX_VALUE, 0);
            assertTrue(visited.isEmpty());
            outlines.prepare(visible, 0, Long.MAX_VALUE, 1);
            assertTrue(visited.get(0) && visited.cardinality() < visible.size());
            for (int i = 1; i < 180 && visited.cardinality() < visible.size(); i++) {
                outlines.prepare(visible, 0, Long.MAX_VALUE, 1);
            }
            assertEquals(visible.size(), visited.cardinality());
            outlines.prepare(visible.subList(0, 1), 0, Long.MAX_VALUE, 1);
            assertEquals(0, outlines.usedBytes());
        }
    }

    @Test
    void publicSceneInputIsDetachedAndComputesBounds() {
        var originalEntries = new ArrayList<PreviewSceneData.Entry>();
        var entry = new PreviewSceneData.Entry(new BlockPos(-2, 3, 7), List.of(), new ArrayList<>(List.of("facing")));
        originalEntries.add(entry);

        var data = new PreviewSceneData(0xFF123456, originalEntries);
        originalEntries.clear();

        assertEquals(0x123456, data.machineColor());
        assertEquals(List.of(entry), data.entries());
        assertEquals(-2D, data.bounds().minX);
        assertEquals(8D, data.bounds().maxZ);
        assertEquals(1F, data.extent());
        assertEquals(List.of("facing"), data.entries().getFirst().properties());
        assertThrows(
                UnsupportedOperationException.class,
                () -> data.entries().add(new PreviewSceneData.Entry(BlockPos.ZERO, List.of(), List.of())));
    }

    @Test
    void emptySceneHasUnitBounds() {
        var data = new PreviewSceneData(0, List.of());

        assertEquals(1D, data.bounds().getXsize());
        assertEquals(1D, data.bounds().getYsize());
        assertEquals(1D, data.bounds().getZsize());
        assertEquals(1F, data.extent());
    }

    @Test
    void largePlanarScenesBuildAcrossAllAxesWithoutLosingLookupOrder() {
        for (int plane = 0; plane < 3; plane++) {
            var entries = new ArrayList<PreviewSceneData.Entry>();
            for (int u = -198; u <= 213; u++) {
                for (int v = 1; v <= 247; v++) {
                    var pos = switch (plane) {
                        case 0 -> new BlockPos(6568 + u, 98, 10003 + v);
                        case 1 -> new BlockPos(6568 + u, 98 + v, 10003);
                        default -> new BlockPos(6568, 98 + u, 10003 + v);
                    };
                    entries.add(new PreviewSceneData.Entry(pos, List.of(), List.of()));
                }
            }
            long started = System.nanoTime();
            var scene = PreviewRenderScene.create(new PreviewSceneData(0xFFFFFF, entries));
            double elapsedMs = (System.nanoTime() - started) / 1_000_000D;
            System.out.printf("Planar scene axis=%d entries=%d buildMs=%.3f%n", plane, entries.size(), elapsedMs);
            assertEquals(entries.size(), scene.sections().stream().mapToInt(section -> section.entries().size()).sum());
            for (int index = 0; index < entries.size(); index++) {
                assertSame(entries.get(index), scene.at(entries.get(index).position()));
                assertEquals(index, scene.indexAt(entries.get(index).position()));
            }
        }
    }

    @Test
    void fullOffsetsKeepDistinctSelectionIndicesAndEntries() {
        var positions = List.of(
                BlockPos.ZERO,
                new BlockPos(1, 0, 0),
                new BlockPos(1, 4096, 0),
                new BlockPos(2, 0, 0),
                new BlockPos(1, -4096, 0),
                new BlockPos(1 << 26, 0, 0),
                new BlockPos(0, 0, -(1 << 26)),
                new BlockPos(0, 1 << 24, 0),
                new BlockPos(Integer.MAX_VALUE, Integer.MIN_VALUE, 0),
                new BlockPos(-1, 0, 0));
        var entries = positions.stream().map(pos -> new PreviewSceneData.Entry(pos, List.of(), List.of())).toList();
        var scene = PreviewRenderScene.create(new PreviewSceneData(0, entries));

        for (int i = 0; i < positions.size(); i++) {
            var position = positions.get(i).mutable();
            assertEquals(i, scene.indexAt(position));
            assertSame(entries.get(i), scene.at(position));
            var section = scene.atSection(SectionPos.of(position)).getFirst();
            assertEquals(SectionPos.of(position), section.spatialKey());
            assertTrue(section.entries().contains(entries.get(i)));
        }
        var absent = new BlockPos(1, 8192, 0);
        assertNull(scene.at(absent));
        assertEquals(-1, scene.indexAt(absent));
        assertEquals(8, scene.sections().size());
    }

    @Test
    void duplicatePositionsKeepFirstSelectionIndexAndLastEntry() {
        var first = new PreviewSceneData.Entry(BlockPos.ZERO, List.of(), List.of());
        var second = new PreviewSceneData.Entry(new BlockPos(-17, 98, 10003), List.of(), List.of());
        var replacement = new PreviewSceneData.Entry(BlockPos.ZERO, List.of(), List.of());
        var scene = PreviewRenderScene.create(new PreviewSceneData(0xFFFFFF, List.of(first, second, replacement)));
        assertSame(replacement, scene.at(BlockPos.ZERO));
        assertEquals(0, scene.indexAt(BlockPos.ZERO));
        assertEquals(1, scene.indexAt(second.position()));
        assertEquals(3, scene.sections().stream().mapToInt(section -> section.entries().size()).sum());
    }

    @Test
    void largeSceneKeepsEveryEntryWithBoundedBatchesAndSpatialLookup() {
        var entries = new ArrayList<PreviewSceneData.Entry>();
        for (int x = 0; x < 48; x++) {
            for (int y = 0; y < 48; y++) {
                for (int z = 0; z < 48; z++) {
                    entries.add(new PreviewSceneData.Entry(new BlockPos(x, y, z), List.of(), List.of()));
                }
            }
        }
        var scene = PreviewRenderScene.create(new PreviewSceneData(0xFFFFFF, entries));
        assertEquals(entries.size(), scene.sections().stream().mapToInt(section -> section.entries().size()).sum());
        assertTrue(scene.sections().stream().allMatch(section -> section.entries().size() <= 512));
        assertTrue(scene.sections().size() > 128);
        assertEquals(8, scene.atSection(SectionPos.of(BlockPos.ZERO)).size());
        assertEquals(8, scene.atSection(SectionPos.of(new BlockPos(47, 47, 47))).size());
        assertTrue(scene.animated().isEmpty());
        for (int index : new int[] { 0, 1234, entries.size() - 1 }) {
            assertSame(entries.get(index), scene.at(entries.get(index).position()));
            assertEquals(index, scene.indexAt(entries.get(index).position()));
        }
    }

    @Test
    void negativeCoordinatesAndBoundsUseActualBatchExtents() {
        var entry = new PreviewSceneData.Entry(new BlockPos(-17, -1, -33), List.of(), List.of());
        var scene = PreviewRenderScene.create(new PreviewSceneData(0xFFFFFF, List.of(entry)));
        var section = scene.atSection(SectionPos.of(entry.position())).getFirst();
        assertEquals(-17D, section.bounds().minX);
        assertEquals(-16D, section.bounds().maxX);
        assertEquals(-33D, section.bounds().minZ);
        assertEquals(-32D, section.bounds().maxZ);
        assertNull(scene.at(BlockPos.ZERO));
        assertEquals(-1, scene.indexAt(BlockPos.ZERO));
    }
}
