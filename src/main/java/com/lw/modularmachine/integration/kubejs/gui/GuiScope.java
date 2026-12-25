package com.lw.modularmachine.integration.kubejs.gui;

/** A failed operation invalidates its transaction even if script code catches the exception. */
final class GuiScope {

    private final Thread owner = Thread.currentThread();
    private boolean closed;
    private volatile boolean valid = true;

    private void check() {
        if (Thread.currentThread() != owner || closed) {
            valid = false;
            throw new IllegalStateException("GUI scope has ended or belongs to another thread");
        }
    }

    void change(Runnable operation) {
        check();
        try {
            operation.run();
        } catch (RuntimeException | LinkageError failure) {
            valid = false;
            throw failure;
        }
    }

    boolean seal() {
        check();
        close();
        return valid;
    }

    void close() {
        closed = true;
    }
}
