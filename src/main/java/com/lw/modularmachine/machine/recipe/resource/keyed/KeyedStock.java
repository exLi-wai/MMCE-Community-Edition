package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * One bounded persisted local stock; keys never share balances, only capacity.
 */
public final class KeyedStock {

    private final long capacity;
    private final Map<ResourceLocation, Long> balances = new LinkedHashMap<>();
    private Set<ReplenishmentProof> inputProofs;
    private Set<ReplenishmentProof> outputProofs;
    private long total;

    public KeyedStock(long capacity) {
        this.capacity = capacity;
    }

    public List<ResourceLocation> keys() {
        return List.copyOf(balances.keySet());
    }

    public long amount(ResourceLocation key) {
        return balances.getOrDefault(key, 0L);
    }

    public long total() {
        return total;
    }

    public long space() {
        return Math.max(0, capacity - total);
    }

    public void watchInput(ReplenishmentProof proof) {
        if (inputProofs == null) {
            inputProofs = Collections.newSetFromMap(new WeakHashMap<>());
        }
        inputProofs.add(proof);
        var watched = inputProofs;
        proof.onInvalidation(watched, () -> watched.remove(proof));
    }

    public void watchOutput(ReplenishmentProof proof) {
        if (outputProofs == null) {
            outputProofs = Collections.newSetFromMap(new WeakHashMap<>());
        }
        outputProofs.add(proof);
        var watched = outputProofs;
        proof.onInvalidation(watched, () -> watched.remove(proof));
    }

    public void invalidateProofs() {
        invalidate(inputProofs);
        invalidate(outputProofs);
        inputProofs = null;
        outputProofs = null;
    }

    private static void invalidate(Set<ReplenishmentProof> proofs) {
        if (proofs != null) {
            var watched = List.copyOf(proofs);
            proofs.clear();
            watched.forEach(ReplenishmentProof::invalidate);
        }
    }

    public long move(ResourceLocation key, long delta, boolean simulate) {
        long actual = Math.clamp(delta, -amount(key), space());
        if (!simulate && actual != 0) {
            applyChange(key, actual);
        }
        return actual;
    }

    private void applyChange(ResourceLocation key, long delta) {
        long updated = amount(key) + delta;
        if (updated == 0) {
            balances.remove(key);
        } else {
            balances.put(key, updated);
        }
        total += delta;
        if (delta > 0) {
            invalidate(outputProofs);
            outputProofs = null;
        } else {
            invalidate(inputProofs);
            inputProofs = null;
        }
    }

    public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
        if (move(key, delta, true) != delta) {
            throw new IllegalStateException("Keyed hatch has insufficient stock or space");
        }
        move(key, delta, false);
        return commit -> {
            if (!commit && delta != 0) {
                if (delta > amount(key) || delta < 0 && total > Long.MAX_VALUE + delta) {
                    throw new IllegalStateException("Keyed hatch rollback could not restore exact stock");
                }
                applyChange(key, -delta);
            }
        };
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        balances.forEach((key, value) -> tag.putLong(key.toString(), value));
        return tag;
    }

    public void load(CompoundTag tag) {
        load(tag, capacity);
    }

    public void load(CompoundTag tag, long savedAmountLimit) {
        prepareLoad(tag, savedAmountLimit).run();
        invalidateProofs();
    }

    public Runnable prepareLoad(CompoundTag tag, long savedAmountLimit) {
        var saved = new LinkedHashMap<ResourceLocation, Long>();
        long restored = 0;
        for (var name : tag.getAllKeys()) {
            var key = ResourceLocation.tryParse(name);
            long amount = Math.min(tag.getLong(name), savedAmountLimit - restored);
            if (key != null && amount > 0) {
                saved.merge(key, amount, Long::sum);
                restored += amount;
            }
        }
        long savedTotal = restored;
        return () -> {
            balances.clear();
            balances.putAll(saved);
            total = savedTotal;
        };
    }
}
