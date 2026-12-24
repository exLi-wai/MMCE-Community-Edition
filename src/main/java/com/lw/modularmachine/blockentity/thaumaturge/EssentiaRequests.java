package com.lw.modularmachine.blockentity.thaumaturge;

import net.minecraft.resources.ResourceLocation;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.TreeSet;

/** Internal outstanding promises. Rotation must not extend their lifetime. */
final class EssentiaRequests {

    private final LinkedHashMap<ResourceLocation, Long> remaining = new LinkedHashMap<>();
    private static final int IDLE_TICKS = 60;
    private final int pollInterval;
    private final HashMap<ResourceLocation, Deadline> deadlines = new HashMap<>();
    private final TreeSet<Deadline> byExpiry = new TreeSet<>(
            Comparator.comparingLong(Deadline::tick).thenComparing(Deadline::key));

    private record Deadline(ResourceLocation key, long tick) {}

    EssentiaRequests(int pollInterval) {
        if (pollInterval <= 0)
            throw new IllegalArgumentException("Invalid essentia poll interval");
        this.pollInterval = pollInterval;
    }

    // Allow one visit per preceding key plus the normal idle grace. Only new
    // reservations and actual progress can renew a lease, never polling alone.
    private void renew(ResourceLocation key, long now) {
        long until = Math.addExact(now, IDLE_TICKS + (remaining.size() - 1L) * pollInterval);
        var old = deadlines.get(key);
        if (old != null) {
            if (old.tick() >= until)
                return;
            byExpiry.remove(old);
        }
        var next = new Deadline(key, until);
        deadlines.put(key, next);
        byExpiry.add(next);
    }

    private long reserved;

    long space(long free, long now) {
        while (!byExpiry.isEmpty() && byExpiry.first().tick() < now) {
            var key = byExpiry.removeFirst().key();
            deadlines.remove(key);
            reserved -= remaining.remove(key);
        }
        return Math.max(0, free - reserved);
    }

    long request(ResourceLocation key, long additional, long free, long now) {
        long accepted = Math.min(additional, space(free, now));
        if (accepted <= 0)
            return 0;
        remaining.merge(key, accepted, Math::addExact);
        renew(key, now);
        reserved += accepted;
        return accepted;
    }

    long expiry(ResourceLocation key) {
        var deadline = deadlines.get(key);
        return deadline == null ? Long.MIN_VALUE : deadline.tick();
    }

    long deficit(ResourceLocation key, long now) {
        return expiry(key) < now ? 0 : remaining.get(key);
    }

    ResourceLocation first(long now) {
        space(0, now);
        return remaining.isEmpty() ? null : remaining.firstEntry().getKey();
    }

    void rotate(ResourceLocation key) {
        var value = remaining.get(key);
        if (value != null)
            remaining.putLast(key, value);
    }

    boolean delivered(ResourceLocation key, long moved, long now) {
        var previous = remaining.get(key);
        if (previous == null || moved <= 0 || expiry(key) < now)
            return false;
        reserved -= Math.min(previous, moved);
        if (moved >= previous) {
            remaining.remove(key);
            byExpiry.remove(deadlines.remove(key));
        } else {
            remaining.put(key, previous - moved);
            renew(key, now);
        }
        return true;
    }

    void clear() {
        remaining.clear();
        deadlines.clear();
        byExpiry.clear();
        reserved = 0;
    }

    /**
     * Fixed lifetime and monotonic game time keep refreshed keys in expiry order.
     */
    static final class Expirations {

        private final LinkedHashMap<ResourceLocation, Long> entries = new LinkedHashMap<>();
        private final int lifetime;

        Expirations(int lifetime) {
            this.lifetime = lifetime;
        }

        long expiry(ResourceLocation key) {
            return entries.getOrDefault(key, Long.MIN_VALUE);
        }

        boolean refresh(ResourceLocation key, long now) {
            var old = entries.putLast(key, Math.addExact(now, lifetime));
            return old == null || old < now;
        }

        ResourceLocation pollExpired(long now) {
            if (entries.isEmpty() || entries.firstEntry().getValue() >= now)
                return null;
            return entries.pollFirstEntry().getKey();
        }

        void clear() {
            entries.clear();
        }
    }
}
