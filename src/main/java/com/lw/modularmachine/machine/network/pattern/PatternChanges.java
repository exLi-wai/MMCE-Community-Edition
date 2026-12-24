package com.lw.modularmachine.machine.network.pattern;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Internal committed ledger changes. Container identity includes the
 * generation, also for retired returns. A null job means the unowned share
 * except for slot-wide events.
 */
public record PatternChanges(long revision, Set<Change> details, boolean overflow) {

    static final int MAX_DETAILS = 128;

    public enum Reason {
        PATTERN,
        RECEIVE,
        // Only positive additions to keys already present in this exact share.
        REPLENISH,
        CONSUME,
        HOLD,
        RELEASE,
        FINISH,
        RETURN_REQUEST,
        RETURN_SETTLED,
        RUN_DEBIT
    }

    public record Change(PatternContainerRef address, UUID job, Reason reason) {

        public boolean slotWide() {
            return reason == Reason.PATTERN || reason == Reason.RETURN_REQUEST;
        }
    }

    static final class Batch {

        private final Set<Change> details = new LinkedHashSet<>();
        private boolean overflow;

        void add(PatternContainerRef address, UUID job, Reason reason) {
            if (!overflow && details.add(new Change(address, job, reason)) && details.size() > MAX_DETAILS) {
                details.clear();
                overflow = true;
            }
        }

        PatternChanges freeze(long revision) {
            return new PatternChanges(revision, Collections.unmodifiableSet(new LinkedHashSet<>(details)), overflow);
        }
    }
}
