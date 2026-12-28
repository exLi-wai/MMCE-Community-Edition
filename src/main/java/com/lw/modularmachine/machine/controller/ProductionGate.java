package com.lw.modularmachine.machine.controller;

/** Live production permission, including structure, pauses, pattern state and callback guards. */
@FunctionalInterface
public interface ProductionGate {

    boolean canCommitProduction();
}
