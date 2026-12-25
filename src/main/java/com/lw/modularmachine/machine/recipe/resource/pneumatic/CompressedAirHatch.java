package com.lw.modularmachine.machine.recipe.resource.pneumatic;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;

/**
 * Live access to a single native air handler. Quantities are not duplicated in
 * recipe storage.
 */
public interface CompressedAirHatch {

    /** True while this physical hatch identity is still the selected live endpoint. */
    default boolean current() {
        return true;
    }

    int air();

    int volume();

    int outputSpace();

    /**
     * Observe every change to air, pressure volume, output capacity or endpoint
     * availability, including zero-stock endpoints. The hatch keeps the callback
     * weakly; planning owns it until the returned observation is closed.
     */
    Observation observeAirChanges(Runnable changed);

    @FunctionalInterface
    interface Observation extends AutoCloseable {

        @Override
        void close();
    }

    /** Recheck both air and volume so a volume upgrade cannot reuse an earlier pressure proof. */
    RecipeResourceParticipant acquireAirChange(int expectedAir, int expectedVolume, int delta);

    void publishAirChange();
}
