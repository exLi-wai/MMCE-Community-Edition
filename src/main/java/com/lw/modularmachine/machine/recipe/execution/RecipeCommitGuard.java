package com.lw.modularmachine.machine.recipe.execution;

import java.util.List;
import java.util.Objects;

/**
 * Server-thread preflight. A successful check does not itself commit or consume
 * a run.
 */
public final class RecipeCommitGuard {

    private RecipeCommitGuard() {}

    public static boolean validate(RecipeExecutionTicket ticket) {
        Objects.requireNonNull(ticket, "ticket");
        return ticket.commitCurrent();
    }

    /**
     * Grouped run views share all physical hatches. Each selected pattern receipt
     * still has its own proof.
     */
    public static boolean validateViews(RecipeExecutionTicket root, List<RecipeExecutionTicket> views) {
        for (var view : views) {
            if (!root.sharesCapture(view) || view.patternSource() != null && !view.patternSource().current()) {
                return false;
            }
        }
        if (!validate(root)) {
            return false;
        }
        for (var view : views) {
            if (view.patternSource() != null && !view.patternSource().current()) {
                return false;
            }
        }
        return true;
    }
}
