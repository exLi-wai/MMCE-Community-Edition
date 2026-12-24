package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class KeyedRequestObservers {

    private final Map<ReplenishmentProof, Set<ResourceLocation>> observed = new WeakHashMap<>();

    public void watch(ResourceLocation key, ReplenishmentProof proof) {
        if (proof != null && proof.current()) {
            observed.computeIfAbsent(proof, unused -> new HashSet<>()).add(key);
            proof.onInvalidation(this, () -> observed.remove(proof));
        }
    }

    public void changed(ResourceLocation key, ReplenishmentProof publisher) {
        for (var proof : new ArrayList<>(observed.keySet())) {
            var keys = observed.get(proof);
            if (proof != publisher && keys != null && keys.contains(key)) {
                proof.invalidate();
            }
            if (!proof.current()) {
                observed.remove(proof);
            }
        }
    }

    public void invalidate() {
        var proofs = new ArrayList<>(observed.keySet());
        observed.clear();
        proofs.forEach(ReplenishmentProof::invalidate);
    }
}
