package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.component.StorageHost;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Objects;

/**
 * Internal lifecycle shared by independent stores. One named compound and one
 * revision per physical store, including all its slots or tanks.
 */
public abstract sealed class StorageComponent implements BlockEntityComponent.Staged
                                              permits ItemStorageComponent, TankStorageComponent, EnergyStorageComponent {

    /**
     * The enclosing format writes and validates its own header before this
     * component runs.
     */
    interface SharedTag extends StorageHost {

        boolean enabled();

        PreparedLoad prepareHeader(CompoundTag tag, CompoundTag data);

        PreparedLoad reject(Tag data);
    }

    private final StorageHost host;
    private final String key;
    final StorageAccess access;
    private long revision;
    private boolean restoring;
    private boolean detached;
    final ResourceStartLeases leases;

    StorageComponent(StorageHost host, String key, StorageAccess access) {
        this.host = Objects.requireNonNull(host);
        if (key.isBlank()) {
            throw new IllegalArgumentException("Missing storage key");
        }
        this.key = key;
        this.access = Objects.requireNonNull(access);
        leases = new ResourceStartLeases(this::checkThread, this::advanceRevision, host::storageChanged);
    }

    public final boolean ownedBy(BlockEntity entity) {
        return owner() == entity;
    }

    public final String nbtKey() {
        return key;
    }

    public final long revision() {
        return revision;
    }

    final BlockEntity owner() {
        return host.storageOwner();
    }

    final void checkThread() {
        if (owner().getLevel() instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Storage access");
        }
    }

    boolean enabled() {
        return !(host instanceof SharedTag shared) || shared.enabled();
    }

    final boolean attachedToOwner() {
        checkThread();
        return !detached && !owner().isRemoved() && enabled();
    }

    final boolean available() {
        return attachedToOwner() && !restoring && !inTransaction();
    }

    private boolean currentOwner() {
        var entity = owner();
        return entity.getLevel() instanceof ServerLevel server && server.hasChunkAt(entity.getBlockPos()) && server.getBlockEntity(entity.getBlockPos()) == entity;
    }

    final boolean canTransfer() {
        return !host.loadingComponents() && available() && currentOwner() && !RecipeLifecyclePublisher.isDispatching();
    }

    final void beforeWrite() {
        checkThread();
        if (restoring) {
            return;
        }
        if (owner().getLevel() instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
            throw new IllegalStateException("Cannot mutate storage during a read-only recipe notification");
        }
        if (host.loadingComponents() || revision == Long.MAX_VALUE || detached || owner().isRemoved() || !enabled()) {
            throw new IllegalStateException("Storage is unavailable");
        }
        host.beforeStorageWrite();
    }

    final void requireRevision(long expected) {
        checkThread();
        // Several different tanks of the same store can participate in one transaction.
        if (host.loadingComponents() || restoring || detached || owner().isRemoved() || !enabled() || revision != expected || !currentOwner()) {
            throw new IllegalStateException("Stale or unavailable storage");
        }
    }

    private void advanceRevision() {
        revision = Math.incrementExact(revision);
    }

    final void changed() {
        if (!restoring && owner().getLevel() instanceof ServerLevel) {
            checkThread();
            advanceRevision();
            host.storageChanged();
        }
    }

    /** Signals must reflect committed contents even during a reentrant transfer. */
    interface ComparatorSource {

        int comparatorSignal();
    }

    static int storageSignal(long amount, long capacity) {
        return capacity <= 0 ? 0 : (int) Math.round(15 * ((double) Math.clamp(amount, 0L, capacity) / capacity));
    }

    public abstract boolean inTransaction();

    abstract void writeContents(CompoundTag data, HolderLookup.Provider registries);

    abstract PreparedLoad prepareContents(CompoundTag data, HolderLookup.Provider registries);

    @Override
    public final void save(CompoundTag tag, HolderLookup.Provider registries) {
        checkThread();
        if (enabled()) {
            var data = host instanceof SharedTag ? tag.getCompound(key) : new CompoundTag();
            writeContents(data, registries);
            tag.put(key, data);
        }
    }

    @Override
    public final void validateLoad() {
        checkThread();
        if (restoring || revision == Long.MAX_VALUE || inTransaction() || owner().getLevel() instanceof ServerLevel && RecipeLifecyclePublisher.isDispatching()) {
            throw new IllegalStateException("Cannot reload busy storage");
        }
    }

    /**
     * Full host load replaces the entire store. Missing contents mean an empty
     * store. Partial visual updates bypass restore and leave storage intact.
     */
    @Override
    public final PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider registries) {
        host.claimComponentRestore(this);
        host.beforeStorageWrite();
        Tag raw = Objects.requireNonNullElseGet(tag.get(key), CompoundTag::new);
        PreparedLoad header;
        PreparedLoad contents;
        try {
            if (!(raw instanceof CompoundTag data)) {
                throw new IllegalArgumentException("Invalid storage compound: " + key);
            }
            header = host instanceof SharedTag shared ? shared.prepareHeader(tag, data) : PreparedLoad.EMPTY;
            contents = prepareContents(data, registries);
        } catch (IllegalArgumentException invalid) {
            if (!(host instanceof SharedTag shared)) {
                throw invalid;
            }
            return shared.reject(raw);
        }
        return new PreparedLoad(() -> {
            restoring = true;
            try {
                header.install().run();
                contents.install().run();
                if (owner().getLevel() instanceof ServerLevel) {
                    advanceRevision();
                }
            } finally {
                restoring = false;
            }
        }, () -> {
            contents.publish().run();
            if (owner().getLevel() instanceof ServerLevel) {
                host.storageChanged();
            }
            header.publish().run();
        });
    }

    @Override
    public final void attached() {
        detached = false;
    }

    @Override
    public final void detach() {
        detached = true;
    }
}
