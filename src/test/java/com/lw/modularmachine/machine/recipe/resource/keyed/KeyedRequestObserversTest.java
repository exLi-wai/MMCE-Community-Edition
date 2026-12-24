package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyedRequestObserversTest {

    private static final ResourceLocation FIRST = ResourceLocation.parse("test:first");
    private static final ResourceLocation SECOND = ResourceLocation.parse("test:second");

    @Test
    void invalidationExpiresEveryObservedProofAndAllowsFreshRegistrations() {
        var observers = new KeyedRequestObservers();
        var first = new ReplenishmentProof();
        var shared = new ReplenishmentProof();
        observers.watch(FIRST, first);
        observers.watch(FIRST, shared);
        observers.watch(SECOND, shared);
        assertTrue(first.current());
        assertTrue(shared.current());

        observers.invalidate();
        assertFalse(first.current());
        assertFalse(shared.current());

        var freshFirst = new ReplenishmentProof();
        var freshSecond = new ReplenishmentProof();
        observers.watch(FIRST, freshFirst);
        observers.watch(SECOND, freshSecond);
        assertTrue(freshFirst.current());
        assertTrue(freshSecond.current());

        observers.changed(FIRST, freshFirst);
        assertTrue(freshFirst.current(), "A proof must not invalidate itself as the publisher");
        assertTrue(freshSecond.current(), "An unrelated key must not invalidate another proof");
        observers.changed(FIRST, null);
        assertFalse(freshFirst.current());
        assertTrue(freshSecond.current());
        observers.changed(SECOND, null);
        assertFalse(freshSecond.current());
    }
}
