package com.lw.modularmachine.machine.recipe;

/**
 * Internal server-thread demand for one unfinished search catalog. The search
 * owner releases it on cancellation or before its next lookup. The shared
 * compiler never holds a controller, scheduler or listener.
 */
public final class RecipeCatalogRequest implements AutoCloseable {

    private ModifiedRecipeCatalogCompiler pending;

    void await(ModifiedRecipeCatalogCompiler compiler) {
        if (pending != compiler) {
            close();
            pending = compiler;
            compiler.retain();
        }
    }

    public boolean preparing() {
        return pending != null;
    }

    @Override
    public void close() {
        if (pending != null) {
            pending.release();
            pending = null;
        }
    }
}
