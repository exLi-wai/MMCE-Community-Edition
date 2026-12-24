package com.lw.modularmachine.api.component;

import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * A physical owner and its single-use load authorization, also usable by
 * third-party block entities.
 */
public interface StorageHost {

    BlockEntity storageOwner();

    void claimComponentRestore(BlockEntityComponent component);

    /** Block reentrant writes while the host decodes and installs a full load. */
    default boolean loadingComponents() {
        return false;
    }

    default void beforeStorageWrite() {}

    default void storageChanged() {
        storageOwner().setChanged();
    }
}
