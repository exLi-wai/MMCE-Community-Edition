package com.lw.modularmachine.client.preview.model;

import net.minecraft.core.Vec3i;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.HashCommon;

import java.util.Objects;

/** Internal full-range offsets. Vec3i's own hash clusters on large planes. */
public enum PreviewCoordinates implements Hash.Strategy<Vec3i> {

    INSTANCE;

    @Override
    public int hashCode(Vec3i pos) {
        return HashCommon.mix(HashCommon.mix(pos.getX()) + pos.getY()) + pos.getZ();
    }

    @Override
    public boolean equals(Vec3i first, Vec3i second) {
        return Objects.equals(first, second);
    }
}
