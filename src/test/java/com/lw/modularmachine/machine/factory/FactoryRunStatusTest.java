package com.lw.modularmachine.machine.factory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import com.lw.modularmachine.machine.recipe.FactoryRunResourceResult;
import org.junit.jupiter.api.Test;

class FactoryRunStatusTest {
  @Test
  void resourcePlanningWaitsWithoutBeingClassifiedAsStaleOrMissing() {
    var status = FactoryRunStatus.from(FactoryRunResourceResult.RESOURCE_PLANNING);

    assertEquals(FactoryThreadState.State.WAITING, status.state());
    assertEquals(FactoryThreadState.Reason.RESOURCE_PLANNING, status.reason());
  }
}
