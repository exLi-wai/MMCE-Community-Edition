package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Pure frozen Chemical draws. IO and progress select independent seed domains;
 * row order and Random consumption are stable across retries and reloads.
 * Progress -1 denotes startup/completion; nonnegative values identify tick IO.
 */
public final class ChemicalRecipeSampling {

    private ChemicalRecipeSampling() {}

    public static List<ChemicalRequirement> sample(List<ChemicalRequirement> rows, long seed, int instances, RecipeModifier.Io io, int progress) {
        var cursor = new Cursor(rows, seed, instances, io, progress);
        while (!cursor.complete()) {
            cursor.advance(Integer.MAX_VALUE);
        }

        return cursor.result();
    }

    /**
     * Borrows immutable frozen rows. Row setup, each random draw and emission use
     * separate work; yielding never changes the original Random consumption order.
     */
    public static final class Cursor implements AutoCloseable {

        private enum Phase {
            ROW,
            DRAW,
            EMIT,
            DONE
        }

        private List<ChemicalRequirement> rows;
        private List<ChemicalRequirement> sampled = new ArrayList<>();
        private Random random;
        private final int instances;
        private Phase phase = Phase.ROW;
        private int rowIndex;
        private int attempts;
        private int successes;
        private boolean closed;

        public Cursor(List<ChemicalRequirement> rows, long seed, int instances, RecipeModifier.Io io, int progress) {
            if (instances < 1 || progress < -1) {
                throw new IllegalArgumentException("Invalid chemical sampling scope");
            }
            this.rows = Objects.requireNonNull(rows, "rows");
            Objects.requireNonNull(io, "io");
            this.instances = instances;
            long domain = io == RecipeModifier.Io.INPUT ? 0x16A8B348C96AC3BFL : 0x67E95C90FD643253L;
            random = new Random(seed ^ domain ^ (progress < 0 ? 0 : 0x9E3779B97F4A7C15L * (progress + 1L)));
        }

        public int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed Chemical sampling or negative work budget");
            }
            int used = 0;
            while (!complete() && used < budget) {
                used++;
                switch (phase) {
                    case ROW -> beginRow();
                    case DRAW -> draw();
                    case EMIT -> emit();
                    case DONE -> throw new IllegalStateException("Completed Chemical sampling advanced");
                }
            }

            return used;
        }

        public boolean complete() {
            return !closed && phase == Phase.DONE;
        }

        public List<ChemicalRequirement> result() {
            if (!complete()) {
                throw new IllegalStateException("Chemical sampling is incomplete or closed");
            }
            return Collections.unmodifiableList(sampled);
        }

        private void beginRow() {
            if (rowIndex == rows.size()) {
                phase = Phase.DONE;
                rows = List.of();
                random = null;
                return;
            }
            var row = rows.get(rowIndex);
            if (row.amount() % instances != 0) {
                throw new IllegalArgumentException("Frozen chemical amount is not an exact per-instance demand");
            }
            successes = row.chance() == 1 ? instances : 0;
            attempts = 0;
            phase = row.chance() > 0 && row.chance() < 1 ? Phase.DRAW : Phase.EMIT;
        }

        private void draw() {
            if (random.nextDouble() < rows.get(rowIndex).chance()) {
                successes++;
            }
            if (++attempts == instances) {
                phase = Phase.EMIT;
            }
        }

        private void emit() {
            var row = rows.get(rowIndex++);
            if (successes > 0) {
                sampled.add(new ChemicalRequirement(row.chemical(),
                        Math.multiplyExact(row.amount() / instances, successes), row.selector(), 1, row.ignoreOutputCheck()));
            }
            phase = Phase.ROW;
        }

        @Override
        public void close() {
            closed = true;
            rows = List.of();
            sampled = List.of();
            random = null;
        }
    }
}
