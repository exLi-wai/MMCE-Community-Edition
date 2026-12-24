package com.lw.modularmachine.machine.recipe.execution;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;

/**
 * Shared selector domains and a resumable, last-row-fastest choice cursor.
 * Keys are immutable exact identities; matching and capacities remain separate.
 */
final class SingleKeyInputChoices<K> {

    @FunctionalInterface
    interface Matches<K> {

        boolean test(int row, K key);
    }

    private enum Stage {
        COLLECTING,
        INITIAL,
        NEXT,
        READY,
        EXHAUSTED
    }

    private static final class Domain<K> {

        private final ArrayList<K> keys = new ArrayList<>();
        private final HashSet<K> seen = new HashSet<>();
    }

    private final Domain<K>[] rows;
    private final int[] selected;
    private final int[] first;
    private final Matches<K> matches;
    private final Map<String, Domain<K>> domains = new HashMap<>();
    private Stage stage = Stage.COLLECTING;
    private int row;
    private int scan;
    private int retainedKeys;

    @SuppressWarnings("unchecked")
    SingleKeyInputChoices(int rows, Matches<K> matches) {
        this.rows = (Domain<K>[]) new Domain<?>[rows];
        selected = new int[rows];
        first = new int[rows];
        this.matches = Objects.requireNonNull(matches, "matches");
    }

    void require(int row, String selector) {
        requireCollecting();
        if (rows[row] != null) {
            throw new IllegalStateException("Single-key row is already configured");
        }
        rows[row] = domains.computeIfAbsent(Objects.requireNonNull(selector, "selector"), ignored -> new Domain<>());
    }

    /** The caller supplies first-physical-occurrence order within each selector. */
    void add(String selector, K key) {
        requireCollecting();
        Objects.requireNonNull(selector, "selector");
        Objects.requireNonNull(key, "key");
        var domain = domains.get(selector);
        if (domain != null && domain.seen.add(key)) {
            domain.keys.add(key);
            retainedKeys++;
        }
    }

    void seal() {
        requireCollecting();
        stage = domains.isEmpty() ? Stage.READY : Stage.INITIAL;
    }

    boolean required(int row) {
        return rows[row] != null;
    }

    boolean pending() {
        return stage == Stage.INITIAL || stage == Stage.NEXT;
    }

    boolean ready() {
        return stage == Stage.READY;
    }

    boolean exhausted() {
        return stage == Stage.EXHAUSTED;
    }

    K selected(int row) {
        if (!ready()) {
            throw new IllegalStateException("No complete single-key choice");
        }
        var domain = rows[row];

        return domain == null ? null : domain.keys.get(selected[row]);
    }

    void beginNext() {
        if (!ready()) {
            throw new IllegalStateException("No complete single-key choice to advance");
        }
        row = rows.length - 1;
        scan = -1;
        stage = Stage.NEXT;
    }

    /** Each row transition or matcher visit consumes the same caller's work. */
    int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative single-key choice budget");
        }
        if (stage == Stage.COLLECTING) {
            throw new IllegalStateException("Single-key domains are not sealed");
        }
        int used = 0;
        while (pending() && used < budget) {
            used++;
            if (stage == Stage.INITIAL) {
                initial();
            } else {
                next();
            }
        }

        return used;
    }

    int retainedKeyCount() {
        return retainedKeys;
    }

    int domainCount() {
        return domains.size();
    }

    private void initial() {
        if (row == rows.length) {
            stage = Stage.READY;
            return;
        }
        var domain = rows[row];
        if (domain == null) {
            row++;
        } else if (scan == domain.keys.size()) {
            stage = Stage.EXHAUSTED;
        } else if (matches.test(row, domain.keys.get(scan))) {
            first[row] = scan;
            selected[row] = scan;
            row++;
            scan = 0;
        } else {
            scan++;
        }
    }

    private void next() {
        if (row < 0) {
            stage = Stage.EXHAUSTED;
            return;
        }
        var domain = rows[row];
        if (domain == null) {
            row--;
        } else if (scan == -1) {
            scan = selected[row] + 1;
        } else if (scan == domain.keys.size()) {
            selected[row] = first[row];
            row--;
            scan = -1;
        } else {
            int next = scan++;
            if (matches.test(row, domain.keys.get(next))) {
                selected[row] = next;
                stage = Stage.READY;
            }
        }
    }

    private void requireCollecting() {
        if (stage != Stage.COLLECTING) {
            throw new IllegalStateException("Single-key domains are sealed");
        }
    }
}
