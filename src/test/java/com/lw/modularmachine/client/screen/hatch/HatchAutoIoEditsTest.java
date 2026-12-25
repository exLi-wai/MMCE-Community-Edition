package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.menu.hatch.HatchAutoIoMenu;

import net.minecraft.core.Direction;

import org.junit.jupiter.api.Test;

import static net.minecraft.core.Direction.DOWN;
import static net.minecraft.core.Direction.EAST;
import static net.minecraft.core.Direction.UP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HatchAutoIoEditsTest {

    private final HatchAutoIoEdits edits = new HatchAutoIoEdits();

    private static int bit(Direction face) {
        return 1 << face.get3DDataValue();
    }

    @Test
    void doubleClickSendsBothTargetsAndLateFirstReplyCannotRestoreTheFirstValue() {
        edits.synchronize(0, 0, true);
        assertEquals(HatchAutoIoMenu.button(UP, true, 1), edits.click(UP));
        assertTrue(edits.enabled(UP));
        assertEquals(HatchAutoIoMenu.button(UP, false, 2), edits.click(UP));
        edits.synchronize(bit(UP), 1, true);
        assertFalse(edits.enabled(UP));
        edits.synchronize(0, 2, true);
        edits.synchronize(bit(UP), 1, true);
        assertFalse(edits.enabled(UP));
    }

    @Test
    void mergedConfirmationsReleaseOnlyAcknowledgedFacesAcrossWrap() {
        edits.synchronize(0, 253, true);
        assertEquals(HatchAutoIoMenu.button(UP, true, 254), edits.click(UP));
        assertEquals(HatchAutoIoMenu.button(DOWN, true, 255), edits.click(DOWN));
        assertEquals(HatchAutoIoMenu.button(EAST, true, 0), edits.click(EAST));
        edits.synchronize(bit(DOWN), 255, true);
        assertFalse(edits.enabled(UP));
        assertTrue(edits.enabled(DOWN));
        assertTrue(edits.enabled(EAST));
        edits.synchronize(bit(DOWN), 0, true);
        assertFalse(edits.enabled(EAST));
    }

    @Test
    void externalUpdateIsVisibleWhileAnotherFaceAwaitsARejectedChange() {
        edits.synchronize(0, 9, true);
        edits.click(UP);
        edits.synchronize(bit(EAST), 9, true);
        assertTrue(edits.enabled(EAST));
        assertTrue(edits.enabled(UP));
        edits.synchronize(bit(EAST), 10, true);
        assertFalse(edits.enabled(UP));
        edits.synchronize(0, 10, true);
        assertFalse(edits.enabled(EAST));
    }

    @Test
    void permissionLossClearsPredictionsAndLateReplyDoesNotConfirmNewEdit() {
        edits.synchronize(0, 11, true);
        edits.click(UP);
        edits.synchronize(0, 11, false);
        assertFalse(edits.editable());
        assertFalse(edits.enabled(UP));
        assertEquals(-1, edits.click(EAST));
        edits.synchronize(0, 11, true);
        assertEquals(HatchAutoIoMenu.button(UP, true, 13), edits.click(UP));
        edits.synchronize(bit(EAST), 12, true);
        assertTrue(edits.enabled(EAST));
        assertTrue(edits.enabled(UP));
        edits.synchronize(bit(EAST), 13, true);
        assertFalse(edits.enabled(UP));
    }

    @Test
    void fullWindowDroppedByVanillaDoesNotPreventEditingAfterRegainingPermission() {
        edits.synchronize(0, 0, true);
        for (int i = 0; i < HatchAutoIoMenu.ACK_MASK / 2; i++) {
            assertTrue(edits.click(UP) >= 0);
        }
        assertFalse(edits.canSend());
        assertEquals(-1, edits.click(DOWN));
        edits.synchronize(0, 0, false);
        edits.synchronize(0, 0, true);
        assertEquals(HatchAutoIoMenu.button(DOWN, true, 128), edits.click(DOWN));
        edits.synchronize(0, 128, true);
        assertFalse(edits.enabled(DOWN));
        assertTrue(edits.canSend());
    }

    @Test
    void lostSequencesAcrossPermissionChangesDoNotReuseTheLastEchoOnWrap() {
        edits.synchronize(0, 0, true);
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < HatchAutoIoMenu.ACK_MASK / 2; i++) {
                edits.click(UP);
            }
            edits.synchronize(0, 0, false);
            edits.synchronize(0, 0, true);
        }
        assertEquals(HatchAutoIoMenu.button(UP, true, 255), edits.click(UP));
        assertEquals(HatchAutoIoMenu.button(DOWN, true, 1), edits.click(DOWN));
        edits.synchronize(bit(EAST), 0, true);
        assertTrue(edits.enabled(UP));
        assertTrue(edits.enabled(DOWN));
        edits.synchronize(bit(UP), 1, true);
        assertTrue(edits.enabled(UP));
        assertFalse(edits.enabled(DOWN));
    }
}
