package com.lw.modularmachine.machine.recipe.allocation;

import java.util.ArrayDeque;

/** Test-owned solver lifetimes; never resets or bypasses the shared admission pool. */
final class ItemSolverTestResources {

    private static final ThreadLocal<ArrayDeque<AutoCloseable>> OWNED = ThreadLocal.withInitial(ArrayDeque::new);

    private ItemSolverTestResources() {}

    static <T extends AutoCloseable> T track(T solver) {
        OWNED.get().addLast(solver);
        return solver;
    }

    static void closeAll() {
        var resources = OWNED.get();
        AssertionError failure = null;
        while (!resources.isEmpty()) {
            try {
                resources.removeLast().close();
            } catch (Exception exception) {
                if (failure == null) {
                    failure = new AssertionError("Failed to close a test-owned item solver", exception);
                } else {
                    failure.addSuppressed(exception);
                }
            }
        }
        OWNED.remove();
        if (failure != null) {
            throw failure;
        }
    }
}
