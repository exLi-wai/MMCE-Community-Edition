package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;

/**
 * Owns one local buffer. Adapter units, direction and capacities are supplied
 * by the hatch role.
 */
public final class RecipeBufferComponent implements BlockEntityComponent.Staged {

    /** Internal access for the six local resource adapters. */
    public interface Host {

        RecipeBufferComponent recipeBuffer();
    }

    private final MMBaseBlockEntity owner;
    private final LongSupplier storageLimit;
    private final long savedAmountLimit;
    private final LongEnergyBuffer buffer;
    private final UUID identity = UUID.randomUUID();
    private final String nbtKey;
    private final Set<Runnable> recipeBufferObservers = Collections.newSetFromMap(new WeakHashMap<>());
    private boolean restoring;
    private long observedStorageLimit = Long.MIN_VALUE;

    /**
     * Amount available now, and the next tick at which its transfer allowance can
     * recover.
     */
    public record RecipeBufferSnapshot(long amount, long recoveryTick) {}

    public RecipeBufferComponent(MMBaseBlockEntity owner, long capacity, String nbtKey, boolean input, long savedAmountLimit, LongSupplier storageLimit) {
        this.owner = owner;
        this.storageLimit = storageLimit == null ? () -> capacity : storageLimit;
        this.savedAmountLimit = savedAmountLimit;
        this.nbtKey = nbtKey;
        buffer = new LongEnergyBuffer(
                capacity,
                capacity,
                input,
                () -> owner.getLevel() == null ? 0L : owner.getLevel().getGameTime(),
                this::requireMutation,
                owner::setChanged);
    }

    public UUID identity() {
        return identity;
    }

    public long receive(long amount, boolean simulate) {
        if (!live() || RecipeLifecyclePublisher.isDispatching()) {
            return 0;
        }
        long room = Math.max(0, storageLimit() - buffer.stored());
        return buffer.receiveEnergyLong(Math.min(amount, room), simulate);
    }

    public long available() {
        return live() && storageLimit() > 0 ? buffer.extractableNow() : 0;
    }

    public long space() {
        return live() ? Math.min(Math.max(0, storageLimit() - buffer.stored()), buffer.receivableNow()) : 0;
    }

    private long storageLimit() {
        return storageLimit.getAsLong();
    }

    public long extract(long amount) {
        return live() && !RecipeLifecyclePublisher.isDispatching() ? buffer.extractEnergyLong(amount, false) : 0;
    }

    public long stored() {
        return live() ? buffer.stored() : 0;
    }

    public long capacity() {
        return buffer.capacity();
    }

    public LongEnergyBuffer.Lease acquire() {
        if (!live()) {
            throw new IllegalStateException("Buffered hatch is not live");
        }
        return buffer.acquire();
    }

    public RecipeBufferSnapshot snapshot(boolean output) {
        if (!live()) {
            return new RecipeBufferSnapshot(0, Long.MAX_VALUE);
        }
        long limit = storageLimit();
        long stored = buffer.stored();
        long amount = output ? Math
                .min(Math.max(0, limit - stored), buffer.receivableNow()) : limit > 0 ? buffer.extractableNow() : 0;
        long recovered = output ? Math.max(
                0,
                Math.min(Math.min(limit - stored, buffer.capacity() - stored), buffer.transferLimit())) :
                limit > 0 ? Math
                        .min(stored, buffer.transferLimit()) : 0;
        return new RecipeBufferSnapshot(amount, amount < recovered ? owner.getLevel().getGameTime() + 1 : Long.MAX_VALUE);
    }

    /**
     * Weak subscriptions belong to planning; close explicitly detaches their
     * callbacks.
     */
    public void watch(Runnable observer) {
        if (live() && recipeBufferObservers.add(observer) && recipeBufferObservers.size() == 1) {
            observedStorageLimit = storageLimit();
        }
    }

    public void unwatch(Runnable observer) {
        recipeBufferObservers.remove(observer);
    }

    private void recipeBufferChanged() {
        for (var observer : new ArrayList<>(recipeBufferObservers)) {
            observer.run();
        }
    }

    public void checkStorageLimit() {
        // Inventory-backed limits (life-essence orbs) change independently of the
        // buffer.
        // Cosmetic dirty marks must not repeatedly restart otherwise stable
        // observations.
        if (!buffer.isInTransaction() && !recipeBufferObservers.isEmpty() && live()) {
            long limit = storageLimit();
            if (limit != observedStorageLimit) {
                observedStorageLimit = limit;
                recipeBufferChanged();
            }
        }
    }

    @Override
    public void detach() {
        recipeBufferChanged();
        recipeBufferObservers.clear();
    }

    public BlockEntity owner() {
        return owner;
    }

    public boolean live() {
        if (!(owner.getLevel() instanceof ServerLevel server)) {
            return false;
        }
        ServerThreadGuard.require(server, "Buffered input hatch resource access");
        return !owner.isRemoved() && server.hasChunkAt(owner.getBlockPos()) && server.getBlockEntity(owner.getBlockPos()) == owner;
    }

    private void checkMutation() {
        if (owner.getLevel() instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Buffered input hatch resource mutation");
            if (RecipeLifecyclePublisher.isDispatching()) {
                throw new IllegalStateException("Buffered input hatch mutation during recipe callbacks");
            }
        }
    }

    public void requireMutation() {
        checkMutation();
        if (!restoring && owner.getLevel() instanceof ServerLevel) {
            // Covers external transfers and leases, including rollback.
            // Callbacks only enqueue a later capture, so no observer reads a live lease.
            recipeBufferChanged();
        }
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong(nbtKey, buffer.stored());
    }

    @Override
    public void validateLoad() {
        checkMutation();
        if (buffer.isInTransaction()) {
            throw new IllegalStateException("Cannot replace a leased buffer");
        }
    }

    @Override
    public PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider registries) {
        owner.claimComponentRestore(this);
        long saved = Math.min(tag.getLong(nbtKey), savedAmountLimit);
        return new PreparedLoad(() -> {
            restoring = true;
            try {
                buffer.loadPreservingExcess(saved);
            } finally {
                restoring = false;
            }
        }, () -> {
            if (owner.getLevel() instanceof ServerLevel) {
                recipeBufferChanged();
            }
        });
    }
}
