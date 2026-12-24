package com.lw.modularmachine.client.upgrade;

/**
 * One in-flight tooltip. Progress renews the idle timeout even for very long
 * responses.
 */
final class TooltipRequest {

    private long sequence;
    private long lastActivity = Long.MIN_VALUE;
    private boolean pending;
    private long lastSent = Long.MIN_VALUE;

    void logout() {
        invalidate();
        lastSent = Long.MIN_VALUE;
    }

    void invalidate() {
        sequence++;
        pending = false;
        lastActivity = Long.MIN_VALUE;
    }

    long begin(long now) {
        // Item switches invalidate immediately, but respect the server's global rate
        // limit.
        if (lastSent != Long.MIN_VALUE && now >= lastSent && now - lastSent < 5) {
            return 0;
        }
        if (now >= lastActivity && lastActivity != Long.MIN_VALUE && now - lastActivity < (pending ? 100 : 20)) {
            return 0;
        }
        lastActivity = now;
        lastSent = now;
        pending = true;
        return ++sequence;
    }

    boolean accepts(long id) {
        return pending && sequence == id;
    }

    void received(long now, boolean complete) {
        lastActivity = now;
        pending = !complete;
    }
}
