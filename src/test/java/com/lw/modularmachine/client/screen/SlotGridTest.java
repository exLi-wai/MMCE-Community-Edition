package com.lw.modularmachine.client.screen;

import net.minecraft.client.gui.navigation.ScreenRectangle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SlotGridTest {

    @Test
    void hitTestingSkipsTheTwoPixelGutters() {
        var grid = new SlotGrid(8, 53, 9, 1);
        assertEquals(-1, grid.indexAt(7.99, 53));
        assertEquals(0, grid.indexAt(8, 53));
        assertEquals(0, grid.indexAt(23.99, 68.99));
        assertEquals(-1, grid.indexAt(24, 53));
        assertEquals(-1, grid.indexAt(25.99, 53));
        assertEquals(1, grid.indexAt(26, 53));
        assertEquals(-1, grid.indexAt(8, 69));
        assertEquals(-1, grid.indexAt(8, 71));
    }

    @Test
    void theLastCachedEntryUsesTheSameBoundsForDrawingAndPicking() {
        var grid = new SlotGrid(181, 28, 3, 7);
        var last = grid.cellBounds(20);
        assertEquals(new ScreenRectangle(217, 136, 16, 16), last);
        assertEquals(20, grid.indexAt(last.left(), last.top()));
        assertEquals(20, grid.indexAt(last.right() - 0.01, last.bottom() - 0.01));
        assertEquals(-1, grid.indexAt(last.right(), last.top()));
        assertEquals(-1, grid.indexAt(last.left(), last.bottom()));
        assertEquals(-1, grid.indexAt(235, 136));
        assertEquals(-1, grid.indexAt(217, 154));
        assertThrows(IndexOutOfBoundsException.class, () -> grid.cellBounds(21));
    }
}
