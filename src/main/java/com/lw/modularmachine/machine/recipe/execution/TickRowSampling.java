package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;

import java.util.Random;

/**
 * Internal sampling for one independently seeded row, one draw per unit of
 * work.
 */
public final class TickRowSampling implements AutoCloseable {

    private final long perInstance;
    private final int instances;
    private final double chance;
    private Random random;
    private int draws;
    private int successes;
    private boolean closed;

    static TickRowSampling triggeredItem(FrozenRecipeRun run, TriggeredResourceData.Row row, int index) {
        return triggeredItem(
                row.amount(),
                row.parallelUnaffected() ? 1 : run.parallelInstances(),
                row.chance(),
                run.randomSeed(),
                row.tick(),
                index);
    }

    static TickRowSampling triggeredItem(long full, int instances, double chance, long seed, int tick, int dueIndex) {
        if (tick < 1 || dueIndex < 0) {
            throw new IllegalArgumentException("Invalid trigger sampling scope");
        }
        return new TickRowSampling(full, instances, chance, seed ^ 0x5AF1B012A357FC11L ^ ((long) tick << 32) ^ dueIndex);
    }

    public static TickRowSampling fluid(int full, int instances, double chance, long seed, RecipeModifier.Io io, int progress, int row) {
        if (progress < 0 || row < 0) {
            throw new IllegalArgumentException("Invalid frozen tick fluid sampling scope");
        }
        long domain = io == RecipeModifier.Io.OUTPUT ? 0x1162BACE5D729FD1L : 0x3E48F1FC41A27D63L;

        return new TickRowSampling(full, instances, chance, seed ^ domain ^ ((long) progress << 32) ^ row);
    }

    private TickRowSampling(long full, int instances, double chance, long rowSeed) {
        if (full <= 0 || instances < 1 || full % instances != 0 || !Double.isFinite(chance) || chance < 0 || chance > 1) {
            throw new IllegalArgumentException("Invalid frozen row amount or chance");
        }
        perInstance = full / instances;
        this.instances = instances;
        this.chance = chance;
        successes = chance == 1 ? instances : 0;
        if (chance > 0 && chance < 1) {
            random = new Random(rowSeed);
        }
    }

    public boolean complete() {
        return !closed && (random == null || draws == instances);
    }

    public int advance(int budget) {
        if (closed || budget < 0) {
            throw new IllegalArgumentException("Closed row sampling or negative work");
        }
        int used = 0;
        while (!complete() && used < budget) {
            used++;
            if (random.nextDouble() < chance) {
                successes++;
            }
            draws++;
        }

        return used;
    }

    public long amount() {
        if (!complete()) {
            throw new IllegalStateException("Row sampling is incomplete or closed");
        }
        return Math.multiplyExact(perInstance, successes);
    }

    @Override
    public void close() {
        closed = true;
        random = null;
    }
}
