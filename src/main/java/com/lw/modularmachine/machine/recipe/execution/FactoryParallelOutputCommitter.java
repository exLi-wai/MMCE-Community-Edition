package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;

/** Parallel facade over the same factory-owned resumable output transaction. */
public final class FactoryParallelOutputCommitter {
  private FactoryParallelOutputCommitter() {
  }

  public static boolean flush(FactoryControllerBlockEntity factory, String threadId, FactoryRunSet set) {
    return factory.runCoordinator().advanceOutput(threadId, set) == FactoryOutputEngine.Result.COMMITTED;
  }
}
