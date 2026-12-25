package com.lw.modularmachine.machine.network.pattern;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.codec.NetworkResourceCodecs;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

import java.util.Objects;

/**
 * Internal exact, detached resource identity. Neither a stack count nor an AE
 * key is used as physical storage. No mutable component payload escapes the
 * key.
 */
public final class PatternResourceKey {

    private final NetworkHatchResource identity;
    private final CompoundTag encoded;
    private final int hash;

    private PatternResourceKey(NetworkHatchResource identity, HolderLookup.Provider registries) {
        Objects.requireNonNull(identity, "identity");
        encoded = identity.save(registries).copy();
        this.identity = NetworkHatchResource.load(registries, encoded.copy());
        if (!identity.equals(this.identity)) {
            throw new IllegalArgumentException("Lossy pattern resource components");
        }
        hash = this.identity.hashCode();
    }

    public static PatternResourceKey capture(NetworkHatchResource identity, HolderLookup.Provider registries) {
        return new PatternResourceKey(identity, Objects.requireNonNull(registries, "registries"));
    }

    public static PatternResourceKey load(CompoundTag tag, HolderLookup.Provider registries) {
        // Stored prototypes are count one; do not silently normalize damaged counts.
        var identity = NetworkResourceCodecs.loadCanonical(registries, tag.copy());

        return capture(identity, registries);
    }

    public NetworkHatchResource resource(HolderLookup.Provider registries) {
        return NetworkHatchResource.load(registries, encoded.copy());
    }

    public ResourceType kind() {
        return identity.kind();
    }

    public CompoundTag save() {
        return encoded.copy();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof PatternResourceKey key && identity.equals(key.identity);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
