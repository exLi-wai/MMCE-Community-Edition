package com.lw.modularmachine.machine.controller.query;

import com.lw.modularmachine.api.controller.ControllerSnapshot.RecipeThread;

import java.util.List;

/** Detached controller threads, including idle channels and all paid runs. */
public record ControllerThreads(List<RecipeThread> threads, int extraThreads) {

    public ControllerThreads {
        threads = List.copyOf(threads);
    }
}
