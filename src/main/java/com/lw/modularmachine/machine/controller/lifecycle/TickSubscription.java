package com.lw.modularmachine.machine.controller.lifecycle;

/**
 * Internal, single-owner stage slot. The coordinator claims work at its normal
 * point in the tick. A notification during that work survives its return, even
 * when the completed visit installs a later deadline. No queued timer can fire
 * after replacement or unload.
 */
public final class TickSubscription {

    private long due = Long.MAX_VALUE;
    private long lastVisit = Long.MIN_VALUE;
    private int period;
    private boolean pending;
    private boolean closed;

    TickSubscription() {}

    public void subscribeServerTick(int interval) {
        if (interval <= 0) {
            throw new IllegalArgumentException("Tick interval must be positive");
        }
        if (!closed && interval != period) {
            period = interval;
            due = lastVisit == Long.MIN_VALUE ? Long.MIN_VALUE : after(lastVisit, interval);
        }
    }

    public void scheduleServerTick(long gameTime) {
        if (!closed) {
            period = 0;
            due = gameTime;
        }
    }

    public void wakeUp() {
        if (!closed) {
            pending = true;
        }
    }

    public void unsubscribe() {
        pending = false;
        due = Long.MAX_VALUE;
        period = 0;
    }

    /**
     * Consume before entering domain code, so it cannot recursively claim again.
     */
    public boolean claim(long now) {
        if (closed || now == lastVisit || !pending && (due == Long.MAX_VALUE || now < due)) {
            return false;
        }
        pending = false;
        lastVisit = now;
        due = period == 0 ? Long.MAX_VALUE : after(now, period);
        return true;
    }

    private static long after(long now, int interval) {
        return now > Long.MAX_VALUE - interval ? Long.MAX_VALUE : now + interval;
    }

    void close() {
        closed = true;
        unsubscribe();
    }
}
