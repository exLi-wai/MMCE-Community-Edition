package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Objects;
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
    private final RecipeResourceType<?> type;
    private final boolean input;
    private final LongSupplier storageLimit;
    private final long savedAmountLimit;
    private final LongEnergyBuffer buffer;
    private UUID identity = UUID.randomUUID();
    private final String nbtKey;
    private final Set<Runnable> recipeBufferObservers = Collections.newSetFromMap(new WeakHashMap<>());
    private long observedStorageLimit = Long.MIN_VALUE;

    /**
     * Amount available now, and the next tick at which its transfer allowance can
     * recover.
     */
    public record RecipeBufferSnapshot(long amount, long recoveryTick, long stored) {}

    /** Native hatches keep their component lifecycle and existing scalar NBT key. */
    public <B extends MMBaseBlockEntity & Host> RecipeBufferComponent(B owner, RecipeResourceType<?> type, long capacity, String nbtKey, boolean input, long savedAmountLimit, LongSupplier storageLimit) {
        if (!RecipeResourceDefinitions.isBuiltin(type)) {
            throw new IllegalArgumentException("Native recipe buffer requires a built-in resource type");
        }
        this.owner = Objects.requireNonNull(owner, "owner");
        this.type = Objects.requireNonNull(type, "type");
        this.input = input;
        this.storageLimit = storageLimit == null ? () -> capacity : storageLimit;
        this.savedAmountLimit = savedAmountLimit;
        this.nbtKey = nbtKey;
        buffer = new LongEnergyBuffer(
                capacity,
                capacity,
                input,
                () -> owner.getLevel() == null ? 0L : owner.getLevel().getGameTime(),
                this::checkMutation,
                this::publish);
    }

    void publish() {
        try {
            recipeBufferChanged();
        } finally {
            owner.setChanged();
        }
    }

    static RecipeBufferComponent resolve(BlockEntity entity, RecipeResourceType<?> type, boolean output) {
        var component = component(entity);
        if (component != null && component.owner == entity && component.type == type && component.input != output && component.live() && !component.buffer.isInTransaction()) {
            return component;
        }
        return null;
    }

    /** A shared block can expose ports with different immutable resource types and directions. */
    static boolean differentPort(BlockEntity entity, RecipeResourceType<?> type, boolean output) {
        var component = component(entity);
        return component != null && component.owner == entity && (component.type != type || component.input == output);
    }

    private static RecipeBufferComponent component(BlockEntity entity) {
        return entity instanceof Host host ? host.recipeBuffer() : null;
    }

    public UUID identity() {
        return identity;
    }

    public long receive(long amount, boolean simulate) {
        if (!live() || RecipeLifecyclePublisher.isDispatching() || buffer.isInTransaction()) {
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
        return extract(amount, false);
    }

    public long extract(long amount, boolean simulate) {
        if (!live() || RecipeLifecyclePublisher.isDispatching() || buffer.isInTransaction()) {
            return 0;
        }
        return buffer.extractEnergyLong(amount, simulate);
    }

    public long stored() {
        return live() ? buffer.committedAmount() : 0;
    }

    public long capacity() {
        return buffer.capacity();
    }

    public LongEnergyBuffer.Lease acquire() {
        if (!live()) {
            throw new IllegalStateException("Buffered hatch is not live");
        }
        // Direct adapter leases do not pass through the recipe publication phase.
        requireMutation();
        return buffer.acquire();
    }

    LongEnergyBuffer.Lease reserve(UUID expected) {
        if (!expected.equals(identity) || !live()) {
            throw new IllegalStateException("Buffered resource host changed");
        }
        return buffer.acquire();
    }

    public RecipeBufferSnapshot snapshot(boolean output) {
        if (!live()) {
            return new RecipeBufferSnapshot(0, Long.MAX_VALUE, 0);
        }
        long limit = storageLimit();
        long stored = buffer.stored();
        long amount = output ? Math.min(Math.max(0, limit - stored), buffer.receivableNow()) : limit > 0 ? buffer.extractableNow() : 0;
        long recovered = output ? Math.max(0, Math.min(Math.min(limit - stored, buffer.capacity() - stored), buffer.transferLimit())) : limit > 0 ? Math.min(stored, buffer.transferLimit()) : 0;
        return new RecipeBufferSnapshot(amount, amount < recovered ? owner.getLevel().getGameTime() + 1 : Long.MAX_VALUE, stored);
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
        identity = UUID.randomUUID();
        try {
            recipeBufferChanged();
        } finally {
            recipeBufferObservers.clear();
        }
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
        if (owner.getLevel() instanceof ServerLevel) {
            // External adapters also mutate state outside recipe transactions.
            // Callbacks only enqueue a later capture, so no observer reads a live lease.
            recipeBufferChanged();
        }
    }

    @Override
    public void save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong(nbtKey, buffer.committedAmount());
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
        validateLoad();
        owner.claimComponentRestore(this);
        long saved = Math.min(tag.getLong(nbtKey), savedAmountLimit);
        return new PreparedLoad(() -> {
            validateLoad();
            identity = UUID.randomUUID();
            buffer.loadPreservingExcess(saved);
        }, () -> {
            if (owner.getLevel() instanceof ServerLevel) {
                recipeBufferChanged();
            }
        });
    }
}
