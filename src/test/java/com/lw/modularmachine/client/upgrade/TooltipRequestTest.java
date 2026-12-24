package com.lw.modularmachine.client.upgrade;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TooltipRequestTest {

    @Test
    void slowPagesKeepTheRequestAliveUntilCompletion() {
        var request = new TooltipRequest();
        long id = request.begin(5);
        for (int tick = 35; tick < 200; tick += 30) {
            assertEquals(0, request.begin(tick));
            assertTrue(request.accepts(id));
            request.received(tick, false);
        }
        request.received(201, true);
        assertFalse(request.accepts(id));
        assertEquals(0, request.begin(220));
        assertTrue(request.begin(221) > id);
    }

    @Test
    void timeoutAndItemSwitchInvalidateLatePages() {
        var request = new TooltipRequest();
        long id = request.begin(0);
        assertEquals(0, request.begin(99));
        long retry = request.begin(100);
        assertTrue(retry > id);
        assertFalse(request.accepts(id));
        request.invalidate();
        assertFalse(request.accepts(retry));
        assertEquals(0, request.begin(101));
        assertTrue(request.begin(105) > retry);
    }
}
