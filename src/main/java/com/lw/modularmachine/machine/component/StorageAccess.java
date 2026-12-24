package com.lw.modularmachine.machine.component;

/**
 * Allowed external operations. Internal recipe leases retain their own
 * direction checks.
 */
public enum StorageAccess {

    INPUT,
    OUTPUT,
    BOTH;

    public boolean acceptsInput() {
        return this != OUTPUT;
    }

    public boolean allowsOutput() {
        return this != INPUT;
    }
}
