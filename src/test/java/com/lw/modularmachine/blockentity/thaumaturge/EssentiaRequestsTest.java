package com.lw.modularmachine.blockentity.thaumaturge;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class EssentiaRequestsTest {

    @Test
    void rotationDeliveryAndRefreshRespectCapacityAndDeadlines() {
        var requests = new EssentiaRequests(10);
        var offers = new EssentiaRequests.Expirations(240);
        for (int i = 0; i < 65; i++) {
            assertEquals(2, requests.request(key(i), 2, 132, 0));
            assertTrue(offers.refresh(key(i), 0));
        }
        assertEquals(2, requests.request(key(64), 8, 132, 1));
        assertFalse(offers.refresh(key(64), 1));
        assertEquals(0, requests.space(132, 1));
        for (int i = 0; i < 65; i++) {
            assertEquals(key(i), requests.first(1));
            requests.rotate(key(i));
        }
        assertTrue(requests.delivered(key(64), 3, 1));
        assertEquals(1, requests.deficit(key(64), 60));
        assertEquals(0, requests.space(129, 60));
        assertEquals(128, requests.space(129, 700));
        assertEquals(key(64), requests.first(700));
        assertEquals(129, requests.space(129, 702));
        assertNull(requests.first(702));
        for (int i = 0; i < 64; i++)
            assertEquals(key(i), offers.pollExpired(241));
        assertNull(offers.pollExpired(241));
        assertEquals(241, offers.expiry(key(64)));
        assertEquals(key(64), offers.pollExpired(242));
        requests.request(key(0), 10, 20, 100);
        requests.clear();
        assertEquals(20, requests.space(20, 100));
    }

    @Test
    void tailGetsItsTurnAndPartialDeliveriesSurviveTheNextRound() {
        for (int interval : new int[] { 10, 20 }) {
            int batch = interval == 10 ? 8 : 256;
            var requests = new EssentiaRequests(interval);
            long free = 4096;
            for (int i = 0; i < 65; i++) {
                long amount = i == 64 ? batch + 1 : 1;
                assertEquals(amount, requests.request(key(i), amount, free, 0));
            }
            for (int i = 0; i < 65; i++) {
                long now = (i + 1L) * interval;
                assertEquals(key(i), requests.first(now));
                if (i == 64) {
                    assertTrue(requests.delivered(key(i), batch, now));
                    free -= batch;
                }
                requests.rotate(key(i));
            }
            long next = 66L * interval;
            // Other still-live requests retain their turns ahead of the partial delivery.
            var seen = new HashSet<ResourceLocation>();
            while (next <= 130L * interval) {
                var current = requests.first(next);
                assertNotNull(current);
                if (current.equals(key(64)))
                    break;
                assertTrue(seen.add(current));
                requests.rotate(current);
                next += interval;
            }
            assertTrue(next <= 130L * interval);
            assertEquals(key(64), requests.first(next));
            assertEquals(1, requests.deficit(key(64), next));
            assertTrue(requests.delivered(key(64), 1, next));
            assertEquals(free - 1, requests.space(free - 1, next + 60));
            assertNull(requests.first(next + 60));
        }
    }

    @Test
    void actualProgressRenewsWithoutLettingUnservedRequestsLiveForever() {
        for (int interval : new int[] { 10, 20 }) {
            var requests = new EssentiaRequests(interval);
            for (int i = 0; i < 65; i++)
                requests.request(key(i), 2, 4096, 0);
            for (int i = 0; i < 65; i++) {
                long now = (i + 1L) * interval;
                assertEquals(key(i), requests.first(now));
                assertTrue(requests.delivered(key(i), 1, now));
                requests.rotate(key(i));
            }
            for (int i = 0; i < 65; i++) {
                long now = (66L + i) * interval;
                assertEquals(key(i), requests.first(now));
                requests.rotate(key(i));
            }
            assertEquals(4096, requests.space(4096, 130L * interval + 61));
            assertNull(requests.first(130L * interval + 61));
        }
    }

    private static ResourceLocation key(int index) {
        return ResourceLocation.parse("test:aspect_" + index);
    }
}
