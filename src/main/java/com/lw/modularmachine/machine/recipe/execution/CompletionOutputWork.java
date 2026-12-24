package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.server.level.ServerLevel;

import java.util.List;

/** Prepares final item/fluid draws before the last paid tick acquires resources. */
public final class CompletionOutputWork {

    private CompletionOutputWork() {}

    private static final class Planning implements TickOutputWork.Plan {

        private List<FrozenRecipeRun> runs;
        private int index;

        private Planning(List<FrozenRecipeRun> runs) {
            this.runs = runs;
        }

        private boolean matches(List<FrozenRecipeRun> current) {
            return runs.equals(current);
        }

        @Override
        public boolean pending() {
            return index < runs.size();
        }

        @Override
        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative completion sampling work");
            }
            int used = 0;
            while (pending() && used < budget) {
                var run = runs.get(index);
                if (!run.completionOutputsReady()) {
                    used += run.advanceCompletionOutputs(budget - used);
                }
                if (run.completionOutputsReady() && used < budget) {
                    used++;
                    index++;
                }
            }
            return used;
        }

        @Override
        public void close() {
            // The paid run retains its pure draws across ticket/owner plan replacement.
            runs = List.of();
            index = 0;
        }
    }

    public static boolean prepare(StructureService.StructureSubject owner, List<FrozenRecipeRun> runs) {
        if (!(owner.structureLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) {
            throw new IllegalStateException("Completion sampling outside server thread");
        }
        var finishing = runs.stream()
                .filter(run -> !run.pendingOutput() && run.progress() >= run.duration() - 1)
                .toList();
        if (finishing.isEmpty() || finishing.stream().allMatch(FrozenRecipeRun::completionOutputsReady)) {
            return true;
        }
        var plan = TickOutputWork.forOwner(owner).visit(
                level.getGameTime(), Planning.class, finishing.getFirst().runId(),
                previous -> previous.matches(finishing), () -> new Planning(finishing));
        return !plan.pending();
    }
}
