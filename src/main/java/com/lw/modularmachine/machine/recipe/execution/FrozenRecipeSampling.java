package com.lw.modularmachine.machine.recipe.execution;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import java.util.Random;

/** Deterministic frozen output streams, resumed without changing draw order. */
final class FrozenRecipeSampling {

    private FrozenRecipeSampling() {}

    static ListTag sampledOutputs(ListTag source, long seed, int instances) {
        try (var cursor = new ItemCursor(source, seed, instances)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
            return cursor.takeResult();
        }
    }

    static ListTag sampledFluids(ListTag source, long seed, int instances, boolean input) {
        try (var cursor = new FluidCursor(source, seed, instances, input)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
            return cursor.takeResult();
        }
    }

    /** Borrows private frozen NBT; completion transfers its new result once. */
    abstract static class Cursor implements AutoCloseable {

        enum Phase {
            ROW,
            DRAW,
            RANGE,
            EMIT,
            DONE
        }

        ListTag source;
        ListTag result = new ListTag();
        Random random;
        CompoundTag row;
        Phase phase = Phase.ROW;
        final int instances;
        int index;
        int attempts;
        int attempt;
        double chance;
        boolean closed;

        Cursor(ListTag source, long seed, int instances) {
            if (instances < 1) {
                throw new IllegalArgumentException("Invalid frozen output instances");
            }
            this.source = source;
            this.instances = instances;
            random = new Random(seed);
        }

        final boolean complete() {
            return !closed && phase == Phase.DONE;
        }

        final int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed frozen output sampling or negative budget");
            }
            int used = 0;
            while (!complete() && used < budget) {
                used++;
                switch (phase) {
                    case ROW -> {
                        if (index == source.size()) {
                            phase = Phase.DONE;
                            source = null;
                            random = null;
                            row = null;
                        } else {
                            row = source.getCompound(index++);
                            chance = FrozenRecipeRunCodec.chance(row);
                            attempts = row.getBoolean("parallel_unaffected") ? 1 : instances;
                            attempt = 0;
                            beginRow();
                        }
                    }
                    case DRAW -> draw();
                    case RANGE -> range();
                    case EMIT -> {
                        emit();
                        row = null;
                        phase = Phase.ROW;
                    }
                    default -> throw new IllegalStateException("Invalid frozen output sampling phase");
                }
            }
            return used;
        }

        final ListTag takeResult() {
            if (!complete() || result == null) {
                throw new IllegalStateException("Frozen output sampling is incomplete or consumed");
            }
            var completed = result;
            result = null;
            return completed;
        }

        abstract void beginRow();

        abstract void draw();

        abstract void emit();

        void range() {
            throw new IllegalStateException("This frozen row has no random range");
        }

        @Override
        public final void close() {
            closed = true;
            source = null;
            result = null;
            random = null;
            row = null;
        }
    }

    static final class ItemCursor extends Cursor {

        private long total;
        private long maximum;
        private long minimum;

        ItemCursor(ListTag source, long seed, int instances) {
            super(source, seed, instances);
        }

        @Override
        void beginRow() {
            maximum = row.getLong("amount");
            minimum = row.getLong("max_amount") > 0 ? row.getLong("min_amount") : maximum;
            total = 0;
            if (chance >= 1 && minimum == maximum) {
                total = Math.multiplyExact(maximum, attempts);
                phase = Phase.EMIT;
            } else if (chance >= 1) {
                phase = Phase.RANGE;
            } else if (chance > 0) {
                phase = Phase.DRAW;
            } else {
                phase = Phase.EMIT;
            }
        }

        @Override
        void draw() {
            if (random.nextDouble() < chance) {
                if (minimum != maximum) {
                    phase = Phase.RANGE;
                    return;
                }
                total = Math.addExact(total, maximum);
            }
            nextAttempt();
        }

        @Override
        void range() {
            long width = maximum - minimum + 1;
            long quantity = width <= 0 ? random.nextLong() & Long.MAX_VALUE : minimum + random.nextLong(width);
            total = Math.addExact(total, quantity);
            nextAttempt();
        }

        private void nextAttempt() {
            attempt++;
            if (attempt == attempts) {
                phase = Phase.EMIT;
            } else {
                phase = chance >= 1 ? Phase.RANGE : Phase.DRAW;
            }
        }

        @Override
        void emit() {
            if (total != 0) {
                var copy = row.copy();
                copy.putLong("amount", total);
                copy.remove("chance");
                copy.remove("parallel_unaffected");
                copy.remove("min_amount");
                copy.remove("max_amount");
                result.add(copy);
            }
        }
    }

    static final class FluidCursor extends Cursor {

        private int successes;

        FluidCursor(ListTag source, long seed, int instances, boolean input) {
            super(source, seed ^ (input ? 0x52AA06AB184ECB22L : 0x73BFE15FD01F13B7L), instances);
        }

        @Override
        void beginRow() {
            successes = chance >= 1 ? attempts : 0;
            phase = chance > 0 && chance < 1 ? Phase.DRAW : Phase.EMIT;
        }

        @Override
        void draw() {
            if (random.nextDouble() < chance) {
                successes++;
            }
            if (++attempt == attempts) {
                phase = Phase.EMIT;
            }
        }

        @Override
        void emit() {
            if (successes > 0) {
                int full = row.getInt("amount");
                if (full % attempts != 0) {
                    throw new IllegalArgumentException("Frozen fluid quantity is not an exact per-instance demand");
                }
                var copy = row.copy();
                copy.putInt("amount", Math.multiplyExact(full / attempts, successes));
                copy.remove("chance");
                copy.remove("parallel_unaffected");
                result.add(copy);
            }
        }
    }
}
