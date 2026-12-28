package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Main-thread commit operations. Run ownership, validation and rollback stay in the run states. */
public interface RecipeExecutionHost extends RecipePlanningHost, PatternRunSources.Host {

    void setChanged();

    interface Ordinary extends RecipeExecutionHost, RecipePlanningHost.Ordinary {

        OrdinaryRuns runState();
    }

    interface Factory extends RecipeExecutionHost, RecipePlanningHost.Factory {

        FactoryRuns runState();

        FactoryRunSet runSet(String threadId);

        void warnRunFailure(String threadId, String stage, RuntimeException failure);
    }

    interface OrdinaryRuns {

        RunLease tryAcquireStart();

        UpdateLease acquireUpdate(FrozenRecipeRun expected);
    }

    /** Closing an unresolved lease rolls back the staged run. */
    interface RunLease extends RecipeResourceParticipant, AutoCloseable {

        void install(FrozenRecipeRun run);

        @Override
        void close();
    }

    interface UpdateLease extends RunLease {

        void installFailure(FrozenRecipeRun replacement);

        void installDiscard();
    }

    interface FactoryRuns {

        boolean beginRunStart(String threadId);

        void installRun(String threadId, FrozenRecipeRun run);

        void installRuns(String threadId, List<FrozenRecipeRun> runs);

        void finishRunStart(String threadId, boolean committed);

        boolean removeRunIfSame(String threadId, FrozenRecipeRun expected);

        boolean replaceRunIfSame(String threadId, FrozenRecipeRun expected, FrozenRecipeRun replacement);

        boolean removeRunSetIfSame(String threadId, FactoryRunSet expected);

        boolean replaceRunSetIfSame(String threadId, FactoryRunSet expected, FactoryRunSet replacement);

        boolean applyRunFailureDecisionsIfSame(String threadId, FactoryRunSet expected, Map<UUID, FrozenRecipeRun> replacements, Set<UUID> discarded);
    }
}
