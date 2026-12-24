package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.execution.RecipeItemPayments.InconclusiveAllocationException.Kind;
import com.lw.modularmachine.machine.recipe.execution.RepeatedAllocationFailureDiagnostics.FailureScope;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class RepeatedAllocationFailureDiagnosticsTest {

    @Test
    void reportsFirstAttemptAndEverySixteenthRepeat() {
        var diagnostics = new RepeatedAllocationFailureDiagnostics();
        var scope = new FailureScope(Kind.TOOL, "test:recipe", 1, 2, 3);

        var first = diagnostics.record(scope);
        assertEquals(1, first.attempts());
        assertFalse(first.logRepeatedFailure());
        var repeatedLogs = new ArrayList<Integer>();
        for (int attempt = 2; attempt <= 32; attempt++) {
            var update = diagnostics.record(scope);
            assertEquals(attempt, update.attempts());
            if (update.logRepeatedFailure()) {
                repeatedLogs.add(attempt);
            }
        }
        assertEquals(List.of(16, 32), repeatedLogs);
    }

    @Test
    void restartsCountWhenRecipeOrAnyEpochChanges() {
        var original = new FailureScope(Kind.TOOL, "test:recipe", 1, 2, 3);
        var changedScopes = List.of(
                new FailureScope(Kind.TOOL, "test:other_recipe", 1, 2, 3),
                new FailureScope(Kind.TOOL, "test:recipe", 2, 2, 3),
                new FailureScope(Kind.TOOL, "test:recipe", 1, 3, 3),
                new FailureScope(Kind.TOOL, "test:recipe", 1, 2, 4));
        for (var changed : changedScopes) {
            var diagnostics = new RepeatedAllocationFailureDiagnostics();
            diagnostics.record(original);
            assertEquals(2, diagnostics.record(original).attempts());

            var first = diagnostics.record(changed);
            assertEquals(1, first.attempts(), changed.toString());
            assertFalse(first.logRepeatedFailure(), changed.toString());
            assertEquals(2, diagnostics.record(changed).attempts(), changed.toString());
        }
    }

    @Test
    void resetStartsTheSameScopeAtItsFirstAttempt() {
        var diagnostics = new RepeatedAllocationFailureDiagnostics();
        var scope = new FailureScope(Kind.TOOL, "test:recipe", 1, 2, 3);
        diagnostics.record(scope);
        assertEquals(2, diagnostics.record(scope).attempts());
        diagnostics.reset();

        var first = diagnostics.record(scope);
        assertEquals(1, first.attempts());
        assertFalse(first.logRepeatedFailure());
    }
}
