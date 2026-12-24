package com.lw.modularmachine.machine.recipe.allocation;

import java.util.LinkedHashSet;
import java.util.Objects;

/**
 * Shared admission for detached item solver working sets. A waiting request
 * owns no graph and never means an infeasible input problem. Owners must close
 * abandoned requests; no worker or garbage collector owns their release.
 */
final class ItemSolverMemoryAdmission {

    static final long SHARED_BYTES = 64L * 1024 * 1024;
    static final long CACHE_HIGH_WATER_BYTES = 48L * 1024 * 1024;
    static final long DENSE_SOLVER_BYTES = 8L * 1024 * 1024;
    static final Pool SHARED = new Pool(SHARED_BYTES, CACHE_HIGH_WATER_BYTES);

    private ItemSolverMemoryAdmission() {}

    /** Conservative accounting, including linear witnesses and retained maps. */
    static long linearBytes(int supplies, int rows) {
        return Math.addExact(1024L, Math.addExact(Math.multiplyExact((long) supplies + rows, 384L),
                Math.multiplyExact((long) rows, 192L)));
    }

    static long denseBytes(int supplies, int rows, int maximumEdges) {
        long edges = Math.min((long) supplies * rows, maximumEdges);
        return Math.addExact(linearBytes(supplies, rows), Math.multiplyExact(edges, 256L));
    }

    static long canonicalBytes(int supplies, int rows) {
        // Canonical callback witnesses cannot change selection order by cancelling
        // support cycles, so reserve their full possible positive-flow map too.
        return Math.addExact(linearBytes(supplies, rows), Math.multiplyExact((long) supplies * rows, 64L));
    }

    static final class Pool {

        private final long capacity;
        private final long highWater;
        private final LinkedHashSet<Request> waiting = new LinkedHashSet<>();
        private final LinkedHashSet<Request> cached = new LinkedHashSet<>();
        private long reserved;
        private int active;

        Pool(long capacity, long highWater) {
            if (capacity < 1 || highWater < 0 || highWater > capacity) {
                throw new IllegalArgumentException("Invalid item solver memory bounds");
            }
            this.capacity = capacity;
            this.highWater = highWater;
        }

        Request request(long bytes, Runnable reclaimed) {
            if (bytes < 1) {
                throw new IllegalArgumentException("Item solver memory reservation must be positive");
            }
            return new Request(this, bytes, Objects.requireNonNull(reclaimed, "reclaimed"));
        }

        private synchronized boolean acquire(Request request) {
            if (request.state == State.ACTIVE) {
                cached.remove(request);
                return true;
            }
            if (request.state == State.CLOSED) {
                return false;
            }
            if (request.state == State.NEW) {
                request.state = State.WAITING;
                waiting.add(request);
            }
            if (firstWaiting() != request) {
                return false;
            }
            while (!fits(request) && !cached.isEmpty()) {
                reclaimOldest();
            }
            if (!fits(request)) {
                return false;
            }
            waiting.remove(request);
            reserved = Math.addExact(reserved, request.bytes);
            active++;
            request.state = State.ACTIVE;
            return true;
        }

        private boolean fits(Request request) {
            // An individual legal working set can exceed the normal pool. It proceeds
            // alone instead of waiting for an amount of free room that cannot exist.
            return request.bytes > capacity ? active == 0 : reserved <= capacity - request.bytes;
        }

        private Request firstWaiting() {
            return waiting.isEmpty() ? null : waiting.iterator().next();
        }

        private synchronized void cache(Request request) {
            if (request.state != State.ACTIVE) {
                return;
            }
            cached.add(request);
            while (!cached.isEmpty() && (reserved > highWater || !waiting.isEmpty() && !fits(firstWaiting()))) {
                reclaimOldest();
            }
        }

        private void reclaimOldest() {
            var iterator = cached.iterator();
            var request = iterator.next();
            iterator.remove();
            reserved -= request.bytes;
            active--;
            request.state = State.CLOSED;
            request.reclaimed.run();
        }

        private synchronized void close(Request request) {
            cached.remove(request);
            if (request.state == State.ACTIVE) {
                reserved -= request.bytes;
                active--;
            } else if (request.state == State.WAITING) {
                waiting.remove(request);
            }
            request.state = State.CLOSED;
        }

        synchronized long reservedBytes() {
            return reserved;
        }

        synchronized int waitingCount() {
            return waiting.size();
        }
    }

    private enum State {
        NEW,
        WAITING,
        ACTIVE,
        CLOSED
    }

    static final class Request implements AutoCloseable {

        private final Pool pool;
        private final long bytes;
        private final Runnable reclaimed;
        private volatile State state = State.NEW;

        private Request(Pool pool, long bytes, Runnable reclaimed) {
            this.pool = pool;
            this.bytes = bytes;
            this.reclaimed = reclaimed;
        }

        boolean acquire() {
            return pool.acquire(this);
        }

        boolean active() {
            return state == State.ACTIVE;
        }

        void cache() {
            pool.cache(this);
        }

        @Override
        public void close() {
            pool.close(this);
        }
    }
}
