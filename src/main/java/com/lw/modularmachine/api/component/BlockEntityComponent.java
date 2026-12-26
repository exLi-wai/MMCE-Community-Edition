package com.lw.modularmachine.api.component;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

import java.util.Objects;

/**
 * One instance per host. Override only the lifecycle operations the component
 * owns. Persistence uses the host tag and is independent of compact visual
 * updates.
 */
public interface BlockEntityComponent {

    /** Check live write guards before any component restores state. */
    default void validateLoad() {}

    default void save(CompoundTag tag, HolderLookup.Provider registries) {}

    default void restore(CompoundTag tag, HolderLookup.Provider registries) {}

    /** Parse into detached state. Install must not decode NBT or publish changes. */
    interface Staged extends BlockEntityComponent {

        PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider registries);

        /** Single-component dispatch for other hosts. */
        @Override
        default void restore(CompoundTag tag, HolderLookup.Provider registries) {
            var load = prepareLoad(tag, registries);
            load.install().run();
            load.publish().run();
        }
    }

    record PreparedLoad(Runnable install, Runnable publish) {

        public PreparedLoad {
            Objects.requireNonNull(install);
            Objects.requireNonNull(publish);
        }

        public static final PreparedLoad EMPTY = new PreparedLoad(() -> {});

        public PreparedLoad(Runnable install) {
            this(install, () -> {});
        }
    }

    /** Called after the host joins its level, including chunk reload. */
    default void attached() {}

    /** Release state when the host is permanently replaced or removed. */
    default void removed() {
        detach();
    }

    /** Storage generally has the same cleanup for unload and removal. */
    default void chunkUnloaded() {
        detach();
    }

    /**
     * Release transient observations on removal or chunk unload. May run more than
     * once.
     */
    default void detach() {}
}
