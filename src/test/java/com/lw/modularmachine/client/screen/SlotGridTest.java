package com.lw.modularmachine.client.screen;

import net.minecraft.client.gui.navigation.ScreenRectangle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SlotGridTest {

    @Test
    void hitTestingSkipsTheTwoPixelGutters() {
        var grid = new SlotGrid(8, 53, 9, 1);
        assertEquals(-1, grid.contentAt(7.99, 53, grid.capacity()));
        assertEquals(0, grid.contentAt(8, 53, grid.capacity()));
        assertEquals(0, grid.contentAt(23.99, 68.99, grid.capacity()));
        assertEquals(-1, grid.contentAt(24, 53, grid.capacity()));
        assertEquals(-1, grid.contentAt(25.99, 53, grid.capacity()));
        assertEquals(1, grid.contentAt(26, 53, grid.capacity()));
        assertEquals(-1, grid.contentAt(8, 69, grid.capacity()));
        assertEquals(-1, grid.contentAt(8, 71, grid.capacity()));
    }

    @Test
    void theLastCachedEntryUsesTheSameBoundsForDrawingAndPicking() {
        var grid = new SlotGrid(181, 28, 3, 7);
        var last = grid.contentBounds(20);
        assertEquals(new ScreenRectangle(217, 136, 16, 16), last);
        assertEquals(20, grid.contentAt(last.left(), last.top(), grid.capacity()));
        assertEquals(20, grid.contentAt(last.right() - 0.01, last.bottom() - 0.01, grid.capacity()));
        assertEquals(-1, grid.contentAt(last.right(), last.top(), grid.capacity()));
        assertEquals(-1, grid.contentAt(last.left(), last.bottom(), grid.capacity()));
        assertEquals(-1, grid.contentAt(235, 136, grid.capacity()));
        assertEquals(-1, grid.contentAt(217, 154, grid.capacity()));
        assertThrows(IndexOutOfBoundsException.class, () -> grid.contentBounds(21));
    }

    @Test
    void framesIncludeBordersButContentExcludesThemAndTrailingBlanks() {
        var grid = SlotGrid.fromFrame(-7, 12, 4, 2);
        assertEquals(72, grid.width());
        assertEquals(36, grid.height());
        assertEquals(8, grid.capacity());
        assertEquals(new ScreenRectangle(11, 30, 18, 18), grid.frameBounds(5));
        assertEquals(new ScreenRectangle(12, 31, 16, 16), grid.contentBounds(5));
        for (int y = -1; y <= 36; y++) {
            for (int x = -1; x <= 72; x++) {
                int frame = -1;
                int content = -1;
                for (int index = 0; index < 6; index++) {
                    if (grid.frameBounds(index).containsPoint(x - 7, y + 12)) {
                        frame = index;
                    }
                    if (grid.contentBounds(index).containsPoint(x - 7, y + 12)) {
                        content = index;
                    }
                }
                assertEquals(frame, grid.frameAt(x - 7, y + 12, 6));
                assertEquals(content, grid.contentAt(x - 7, y + 12, 6));
            }
        }
        assertEquals(-1, grid.frameAt(-7.001, 12, 6));
        assertEquals(5, grid.frameAt(28.999, 47.999, 6));
        assertEquals(-1, grid.contentAt(28.999, 47.999, 6));
        assertEquals(-1, grid.frameAt(Double.NaN, 12, 6));
        assertEquals(-1, grid.frameAt(0, 12, 0));
    }

    @Test
    void pagesAndScrolledRowsOnlyExposeThePopulatedSuffix() {
        var grid = SlotGrid.forCount(5, 9);
        assertEquals(new SlotGrid.Range(10, 13), grid.page(1, 13));
        assertEquals(new SlotGrid.Range(5, 13), grid.fromRow(1, 13));
        var last = grid.page(1, 13);
        assertEquals(12, last.index(grid.frameAt(53.99, 0, last.size())));
        assertEquals(-1, last.index(grid.frameAt(54, 0, last.size())));
        assertEquals(-1, last.index(3));
        assertEquals(-1, grid.page(Integer.MAX_VALUE, 13).index(0));
        assertEquals(-1, grid.fromRow(-1, 13).index(0));
        assertEquals(0, grid.page(0, 0).size());
        assertEquals(0, SlotGrid.forCount(5, 0).capacity());
        assertEquals(0, SlotGrid.fitting(17));
        assertEquals(5, SlotGrid.fitting(91));
        assertThrows(IllegalArgumentException.class, () -> grid.requireFits(89, 36));
        assertThrows(IllegalArgumentException.class, () -> grid.requireFits(90, 35));
        assertThrows(IllegalArgumentException.class, () -> SlotGrid.forCount(0, 3));
        assertThrows(IllegalArgumentException.class, () -> SlotGrid.forCount(1, -1));
    }

    @Test
    void clipsIncludePartialRowsForPaintingAndClampToTheLastItem() {
        var grid = SlotGrid.fromFrame(3, 10, 3, 4);
        assertEquals(new SlotGrid.Range(3, 9), grid.visible(28, 64, 10));
        assertEquals(new SlotGrid.Range(0, 10), grid.visible(27, 65, 10));
        assertEquals(new SlotGrid.Range(9, 10), grid.visible(64, 200, 10));
        assertEquals(0, grid.visible(-30, 10, 10).size());
        assertEquals(0, grid.visible(82, 100, 10).size());
        assertEquals(0, grid.visible(30, 30, 10).size());
    }
}
