package com.lw.modularmachine.machine.factory.run;

import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.execution.FactoryRunResourceResult;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FactoryRunStatusTest {

    @Test
    void resourcePlanningWaitsWithoutBeingClassifiedAsStaleOrMissing() {
        var status = FactoryRunStatus.from(FactoryRunResourceResult.RESOURCE_PLANNING);

        assertEquals(FactoryThreadState.State.WAITING, status.state());
        assertEquals(FactoryThreadState.Reason.RESOURCE_PLANNING, status.reason());
    }
}
