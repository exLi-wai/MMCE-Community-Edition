package com.lw.modularmachine.client.preview.render;

import com.lw.modularmachine.api.client.preview.PreviewRenderer;
import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.api.preview.PreviewBlockData;
import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;
import com.lw.modularmachine.client.preview.model.PreviewState;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Part;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PreparedPreviewTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void sameIndexedEntriesHavePerViewCandidateStepsLayersAndVisualData() {
        var tag = new CompoundTag();
        tag.putString("label", "second");
        var second = PreviewBlockData.of(tag);
        var chest = Blocks.CHEST.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        var pos = new BlockPos(-1, 4096, -1);
        var parts = List.of(
                new Part(BlockPos.ZERO, List.of(stone)),
                new Part(pos, List.of(chest, chest), List.of(PreviewBlockData.EMPTY, second)),
                new Part(pos.east(), List.of(stone, chest)));
        var definition = new MachinePreviewDefinition(parts, parts.size(), List.of());
        var prepared = PreparedPreview.build(
                definition.minimum(),
                0xABCDEF,
                Map.of(stone, PreviewState.capture(stone), chest, PreviewState.capture(chest)),
                () -> {});
        var scene = prepared.scene();
        var small = new PreviewBlockView(scene, PreviewRenderer.ALL_LAYERS, 1, PreviewBlockView.Source.THUMBNAIL);
        var detail = new PreviewBlockView(scene, 4096, 1, PreviewBlockView.Source.DETAILS);
        var world = new PreviewBlockView(scene, PreviewRenderer.ALL_LAYERS, 1, PreviewBlockView.Source.WORLD);
        assertSame(prepared.layout().scene().entries().get(1), scene.at(pos));
        assertEquals(1, scene.indexAt(pos));
        assertSame(PreviewBlockData.EMPTY, small.previewData(pos));
        assertSame(second, detail.previewData(pos));
        assertSame(second, world.previewData(pos));
        assertTrue(detail.getBlockState(BlockPos.ZERO).isAir());
        assertSame(stone, small.getBlockState(BlockPos.ZERO));
        detail.setState(4096, 0);
        assertSame(PreviewBlockData.EMPTY, detail.previewData(pos));
        assertSame(chest, small.getBlockState(pos.east()));
        assertSame(stone, detail.getBlockState(pos.east()));
        assertEquals(2, prepared.entityCandidates().size());
        assertThrows(UnsupportedOperationException.class, () -> prepared.entityCandidates().clear());
        assertThrows(UnsupportedOperationException.class, () -> prepared.entityCandidates().get(1L).clear());
        try (var first = new SectionMeshCache(); var other = new SectionMeshCache()) {
            first.setPreviewScene(prepared, PreviewBlockView.Source.THUMBNAIL, 0, 1);
            other.setPreviewScene(prepared, PreviewBlockView.Source.DETAILS, 4096, 2);
            first.setPreviewState(4096, 1);
            other.setPreviewState(0, 2);
        }
        assertEquals(2, prepared.entityCandidates().size());
        assertSame(second, scene.at(pos).previewData(1));
    }

    @Test
    void firstBindingDoesNotInvalidateAndEachCandidateTransitionBumpsEachBatchOnlyOnce() {
        var entries = new ArrayList<PreviewSceneData.Entry>();
        var stone = Blocks.STONE.defaultBlockState();
        var states = List.of(stone, Blocks.IRON_BLOCK.defaultBlockState());
        for (int i = 0; i < 32768; i++) {
            var pos = new BlockPos(i % 32, i / 32 % 32, i / 1024);
            entries.add(new PreviewSceneData.Entry(pos, i == 0 ? List.of(stone) : states, List.of()));
        }
        var scene = PreviewRenderScene.create(new PreviewSceneData(1, entries));
        assertEquals(64, scene.sections().size());
        try (var cache = new SectionMeshCache()) {
            cache.setPreviewScene(scene, 7, -1);
            assertEquals(0, scene.sections().stream().mapToLong(s -> cache.revision(s.key())).sum());
            cache.setPreviewState(7, 1);
            assertEquals(0, scene.sections().stream().mapToLong(s -> cache.revision(s.key())).sum());
            cache.setPreviewState(17, 2);
            assertTrue(scene.sections().stream().allMatch(s -> cache.revision(s.key()) == 1));
            cache.setPreviewState(17, 3);
            assertTrue(scene.sections().stream().allMatch(s -> cache.revision(s.key()) == 2));
        }
    }

    @Test
    void groupedCandidatesMatchDirectNeighborChecksForMixedPeriodsAndFallback() {
        var stone = Blocks.STONE.defaultBlockState();
        for (int count : new int[] { 0, 2, 16, 17 }) {
            var entries = new ArrayList<PreviewSceneData.Entry>();
            for (int i = 0; i < count; i++) {
                var pos = new BlockPos(i * 32 - 1, 15, 15);
                entries.add(new PreviewSceneData.Entry(pos, Collections.nCopies(i + 2, stone), List.of()));
                entries.add(new PreviewSceneData.Entry(pos.offset(1, 1, 1), List.of(stone), List.of()));
            }
            var scene = PreviewRenderScene.create(new PreviewSceneData(1, entries));
            var grouped = PreviewTransitions.index(scene, () -> {});
            assertEquals(count > 16, grouped == PreviewTransitions.DIRECT);
            for (int step : new int[] { Integer.MIN_VALUE, -7, -1, 0, 1, 2, 5, 8, Integer.MAX_VALUE }) {
                var expected = new BitSet();
                var actual = new BitSet();
                PreviewTransitions.DIRECT.markChanged(scene, -1, step, expected);
                grouped.markChanged(scene, -1, step, actual);
                assertEquals(expected, actual);
                assertEquals(expected.isEmpty(), grouped.phase(-1).equals(grouped.phase(step)));
            }
        }
    }

    @Test
    void sameStateDifferentDataInvalidatesAllBatchesInDiagonalSectionsButNeverWraps() {
        var entries = new ArrayList<PreviewSceneData.Entry>();
        var stone = Blocks.STONE.defaultBlockState();
        var tag = new CompoundTag();
        tag.putInt("value", 1);
        var tags = List.of(PreviewBlockData.EMPTY, PreviewBlockData.of(tag));
        for (int x = 15; x < 17; x++) {
            for (int y = 15; y < 17; y++) {
                for (int z = 15; z < 17; z++) {
                    var pos = new BlockPos(x, y, z);
                    if (x + y + z == 45) {
                        entries.add(new PreviewSceneData.Entry(pos, List.of(stone, stone), List.of(), tags));
                    } else {
                        entries.add(new PreviewSceneData.Entry(pos, List.of(stone), List.of()));
                    }
                }
            }
        }
        for (int i = 1; i <= 512; i++) {
            entries.add(new PreviewSceneData.Entry(new BlockPos(16 + i % 16, 16 + i / 16 % 16, 16 + i / 256), List.of(stone), List.of()));
        }
        entries.add(new PreviewSceneData.Entry(new BlockPos(Integer.MAX_VALUE, 1, 1), List.of(stone, stone), List.of(), tags));
        entries.add(new PreviewSceneData.Entry(new BlockPos(Integer.MIN_VALUE, 1, 1), List.of(stone), List.of()));
        var scene = PreviewRenderScene.create(new PreviewSceneData(1, entries));
        assertEquals(11, scene.sections().size());
        try (var cache = new SectionMeshCache()) {
            cache.setPreviewScene(scene, PreviewRenderer.ALL_LAYERS, 0);
            cache.setPreviewState(PreviewRenderer.ALL_LAYERS, 1);
            assertEquals(0, cache.revision(10));
            assertEquals(10, scene.sections().stream().mapToLong(s -> cache.revision(s.key())).sum());
        }
    }
}
