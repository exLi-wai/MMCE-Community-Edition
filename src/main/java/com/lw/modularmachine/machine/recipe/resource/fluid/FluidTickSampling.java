package com.lw.modularmachine.machine.recipe.resource.fluid;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import java.util.Random;

/** One frozen row's original tick-fluid random domain, resumed one draw per work. */
final class FluidTickSampling implements AutoCloseable {
  private final int full;
  private final int instances;
  private final double chance;
  private Random random;
  private int attempts;
  private int successes;
  private boolean closed;

  FluidTickSampling(int full, int instances, double chance, long seed, RecipeModifier.Io io, int progress, int row) {
    if (full <= 0 || instances < 1 || full % instances != 0
        || !Double.isFinite(chance) || chance < 0 || chance > 1 || progress < 0 || row < 0) {
      throw new IllegalArgumentException("Invalid frozen tick fluid sampling scope");
    }
    this.full = full;
    this.instances = instances;
    this.chance = chance;
    successes = chance == 1 ? instances : 0;
    if (chance > 0 && chance < 1) {
      random = new Random(seed ^ (io == RecipeModifier.Io.OUTPUT ? 0x1162BACE5D729FD1L : 0x3E48F1FC41A27D63L)
          ^ ((long) progress << 32) ^ row);
    }
  }

  boolean complete() {
    return !closed && (random == null || attempts == instances);
  }

  int advance(int budget) {
    if (closed || budget < 0) {
      throw new IllegalArgumentException("Closed tick fluid sampling or negative budget");
    }
    int used = 0;
    while (!complete() && used < budget) {
      used++;
      if (random.nextDouble() < chance) {
        successes++;
      }
      attempts++;
    }
    return used;
  }

  int amount() {
    if (!complete()) {
      throw new IllegalStateException("Tick fluid sampling is incomplete or closed");
    }
    return Math.multiplyExact(full / instances, successes);
  }

  @Override
  public void close() {
    closed = true;
    random = null;
  }
}
