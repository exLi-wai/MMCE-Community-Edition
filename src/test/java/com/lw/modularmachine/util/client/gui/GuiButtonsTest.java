package com.lw.modularmachine.util.client.gui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuiButtonsTest {

    private final GuiButtons buttons = new GuiButtons();
    private final List<String> presses = new ArrayList<>();
    private boolean enabled;

    @Test
    void highestLayerHandlesTheClickEvenWhenRegisteredFirst() {
        buttons.addButton(4, 6, 2, 20, 16, ButtonPresets.CLOSE, () -> presses.add("foreground"));
        buttons.addButton(4, 6, 1, 20, 16, ButtonPresets.CLOSE, () -> presses.add("background"));

        assertTrue(buttons.click(0, 0, 4, 6));
        assertEquals(List.of("foreground"), presses);
    }

    @Test
    void lastButtonOnTheSameLayerHandlesTheClick() {
        buttons.addButton(4, 6, 0, 20, 16, ButtonPresets.CLOSE, () -> presses.add("first"));
        buttons.addButton(4, 6, 0, 20, 16, ButtonPresets.CLOSE, () -> presses.add("last"));

        assertTrue(buttons.click(0, 0, 10, 10));
        assertEquals(List.of("last"), presses);
    }

    @Test
    void disabledForegroundConsumesTheClickAndRechecksItsStateOnTheNextClick() {
        buttons.addButton(4, 6, 0, 20, 16, ButtonPresets.CLOSE, () -> presses.add("background"));
        buttons.addButton(4, 6, 1, 20, 16, ButtonPresets.CLOSE, () -> enabled, () -> presses.add("foreground"));

        assertTrue(buttons.click(0, 0, 10, 10));
        assertTrue(presses.isEmpty());
        enabled = true;
        assertTrue(buttons.click(0, 0, 10, 10));
        assertEquals(List.of("foreground"), presses);
    }

    @Test
    void movingTheOriginMovesBothHoverAndClickBounds() {
        buttons.addButton(4, 6, 0, 20, 16, ButtonPresets.CLOSE, () -> presses.add("close"));
        assertTrue(buttons.contains(0, 0, 4, 6));
        assertFalse(buttons.contains(100, 50, 4, 6));
        assertFalse(buttons.click(100, 50, 4, 6));

        assertTrue(buttons.click(100, 50, 104, 56));
        assertTrue(buttons.contains(100, 50, 123.99, 71.99));
        assertTrue(buttons.click(100, 50, 123.99, 71.99));
        assertFalse(buttons.contains(100, 50, 124, 56));
        assertFalse(buttons.click(100, 50, 124, 56));
        assertFalse(buttons.contains(100, 50, 104, 72));
        assertFalse(buttons.click(100, 50, 104, 72));
        assertEquals(List.of("close", "close"), presses);
    }
}
