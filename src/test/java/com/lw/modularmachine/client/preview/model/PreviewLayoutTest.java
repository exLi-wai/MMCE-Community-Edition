package com.lw.modularmachine.client.preview.model;

import com.lw.modularmachine.api.preview.PreviewBlockData;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Part;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads.Segment;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PreviewLayoutTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Part part(int x, int y, int z, Block... blocks) {
        return new Part(new BlockPos(x, y, z), Arrays.stream(blocks).map(Block::defaultBlockState).toList());
    }

    private static MachinePreviewSelection prepare(MachinePreviewDefinition definition, int budget, int... lengths) {
        var selection = new MachinePreviewSelection(definition, 0xFF123456, lengths);
        assertEquals(0, selection.advance(0, 0));
        int total = 0;
        while (selection.building()) {
            int used = selection.advance(budget, Long.MAX_VALUE);
            assertTrue(used <= budget && (used > 0 || !selection.building()));
            total += used;
        }
        assertFalse(selection.failed());
        var layout = selection.layout();
        var expected = definition.layout(lengths);
        assertEquals(expected.size(), total);
        assertEquals(0x123456, layout.scene().machineColor());
        assertEquals(layout.scene().bounds(), layout.bounds());
        assertEquals(layout.scene().extent(), layout.extent());
        for (int i = 0; i < expected.size(); i++) {
            var entry = layout.scene().entries().get(i);
            var expectedPart = expected.get(i);
            assertEquals(expectedPart.offset(), entry.position());
            assertEquals(expectedPart.alternatives(), entry.states());
            assertEquals(expectedPart.previewTags(), entry.previewTags());
            assertEquals(i, layout.indexAt(entry.position()));
        }
        return selection;
    }

    @Test
    void countsAreIndependentFromFirstMaterialAndIncludeAirLayersAndAllCoordinates() {
        var tag = new CompoundTag();
        tag.putString("name", "second");
        var state = Blocks.IRON_BLOCK.defaultBlockState();
        var tags = List.of(PreviewBlockData.EMPTY, PreviewBlockData.of(tag));
        var definition = new MachinePreviewDefinition(
                List.of(
                        part(0, 0, 0, Blocks.STONE),
                        part(Integer.MIN_VALUE, -4096, -9, Blocks.AIR),
                        part(Integer.MAX_VALUE, 4096, 2, Blocks.AIR, Blocks.STONE),
                        new Part(BlockPos.ZERO.above(4096), List.of(state, state), tags)),
                4,
                List.of());
        var selection = prepare(definition, 1);
        var layout = selection.layout();
        assertEquals(3, layout.blocks());
        assertEquals(4294967296L, layout.width());
        assertEquals(8193, layout.height());
        assertEquals(12, layout.depth());
        assertEquals(Map.of(-4096, 0, 0, 1, 4096, 2), layout.layers());
        assertEquals(-4096, layout.layers().lowerKey(0));
        assertEquals(4096, layout.layers().higherKey(0));
        assertTrue(layout.animated());
        assertSame(tags.get(1), layout.scene().entries().getLast().previewData(-1));
        assertEquals(Map.of(Items.STONE, 1, Items.IRON_BLOCK, 1), selection.materials());
        assertThrows(UnsupportedOperationException.class, () -> layout.layers().clear());
        assertThrows(UnsupportedOperationException.class, () -> layout.groups().getFirst().clear());
        assertThrows(UnsupportedOperationException.class, () -> selection.materials().clear());
    }

    @Test
    void segmentedSynchronousAndIncrementalLayoutsMatchWithZeroOrRepeatedBodies() {
        var step = BlockPos.ZERO.east(3);
        var first = new Segment("a", 0, 5, BlockPos.ZERO.above(3), step, 1, 2, 1);
        var second = new Segment("b", 0, 3, BlockPos.ZERO.below(3), step, 0, 1, 0);
        var definition = new MachinePreviewDefinition(
                List.of(
                        part(0, 0, 0, Blocks.GOLD_BLOCK),
                        part(-1, 0, 0, Blocks.IRON_BLOCK),
                        part(0, 0, 0, Blocks.STONE),
                        part(1, 0, 0, Blocks.AIR),
                        part(2, 0, 0, Blocks.IRON_BLOCK),
                        part(0, 0, 0, Blocks.GLASS)),
                1,
                List.of(first, second));
        for (int a : new int[] { 0, 2, 5 }) {
            for (int b : new int[] { 0, 3 }) {
                var full = prepare(definition, 100, a, b);
                var sliced = prepare(definition, 2, a, b);
                assertEquals(full.layout().scene(), sliced.layout().scene());
                assertEquals(full.layout().layers(), sliced.layout().layers());
                assertEquals(full.materials(), sliced.materials());
                assertEquals(3 + a + b, full.layout().blocks());
            }
        }
        var selection = prepare(definition, 1, 5, 3);
        var layout = selection.layout();
        assertEquals(List.of(Items.GOLD_BLOCK, Items.IRON_BLOCK, Items.STONE, Items.GLASS), List.copyOf(selection.materials().keySet()));
        selection.toggleIncluded(1);
        assertEquals(Map.of(Items.GOLD_BLOCK, 1, Items.GLASS, 3), selection.materials());
        assertSame(layout, selection.layout());
        assertFalse(selection.building());
        assertEquals(11, layout.blocks());
    }

    @Test
    void emptyCaptureHasZeroDimensionsAndUnitBounds() {
        var layout = prepare(MachinePreviewDefinition.captured(List.of(), List.of()), 1).layout();
        assertEquals(0, layout.width());
        assertEquals(0, layout.height());
        assertEquals(0, layout.depth());
        assertEquals(1F, layout.extent());
        assertEquals(-1, layout.indexAt(BlockPos.ZERO));
        assertTrue(layout.layers().isEmpty());
        assertFalse(layout.animated());
    }

    @Test
    void invalidLengthsOverflowAndOverlapNeverReplaceTheLastCompleteResult() {
        var parts = List.of(part(1, 0, 0, Blocks.STONE), part(0, 0, 0, Blocks.GLASS));
        var segment = new Segment("a", 0, 3, BlockPos.ZERO, BlockPos.ZERO.east(), 0, 1, 0);
        var selection = prepare(new MachinePreviewDefinition(parts, 1, List.of(segment)), 1, 0);
        var complete = selection.layout();
        assertFalse(selection.setLength(0, 4));
        assertTrue(selection.setLength(0, 3));
        selection.advance(1, Long.MAX_VALUE);
        assertSame(complete, selection.layout());
        selection.advance(3, Long.MAX_VALUE);
        assertTrue(selection.failed());
        assertSame(complete, selection.layout());
        assertEquals(Map.of(Items.STONE, 1), selection.materials());
        assertTrue(selection.setLength(0, 1));
        selection.advance(3, Long.MAX_VALUE);
        assertFalse(selection.failed());
        assertEquals(2, selection.layout().blocks());
        var overflow = new Segment("b", 0, 2, new BlockPos(Integer.MAX_VALUE, 0, 0), BlockPos.ZERO.east(), 0, 1, 0);
        var invalid = new MachinePreviewSelection(new MachinePreviewDefinition(parts, 1, List.of(overflow)), 0, new int[] { 2 });
        invalid.advance(3, Long.MAX_VALUE);
        assertTrue(invalid.failed());
        assertNull(invalid.layout());
        int limit = MachineJeiPayloads.MAX_PARTS - 1;
        var large = new Segment("c", 0, limit, BlockPos.ZERO, BlockPos.ZERO.east(), 0, 1, 0);
        var definition = new MachinePreviewDefinition(List.of(parts.getFirst(), parts.getLast(), parts.getLast()), 2, List.of(large));
        assertThrows(IllegalArgumentException.class, () -> definition.layout(new int[] { limit }));
        assertThrows(IllegalArgumentException.class, () -> definition.layout(new int[0]));
    }
}
