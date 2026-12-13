package com.lw.modularmachine.machine.recipe.execution;

import java.util.Random;

/** One due item's original random stream, resumed one parallel draw per work. */
final class TriggeredItemSampling implements AutoCloseable {
  private final long fullAmount;
  private final int instances;
  private final double chance;
  private Random random;
  private int draws;
  private int successes;
  private boolean closed;

  TriggeredItemSampling(long fullAmount, int instances, double chance, long seed, int tick, int dueIndex) {
    if (fullAmount <= 0 || instances < 1 || fullAmount % instances != 0
        || !Double.isFinite(chance) || chance < 0 || chance > 1 || tick < 1 || dueIndex < 0) {
      throw new IllegalArgumentException("Invalid frozen trigger quantity or sampling scope");
    }
    this.fullAmount = fullAmount;
    this.instances = instances;
    this.chance = chance;
    successes = chance == 1 ? instances : 0;
    if (chance > 0 && chance < 1) {
      random = new Random(seed ^ 0x5AF1B012A357FC11L ^ ((long) tick << 32) ^ dueIndex);
    }
  }

  boolean complete() {
    return !closed && (random == null || draws == instances);
  }

  int advance(int budget) {
    if (closed || budget < 0) {
      throw new IllegalArgumentException("Closed trigger sampling or negative work");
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

  long amount() {
    if (!complete()) {
      throw new IllegalStateException("Trigger sampling is incomplete or closed");
    }
    return Math.multiplyExact(fullAmount / instances, successes);
  }

  @Override
  public void close() {
    closed = true;
    random = null;
  }
}
