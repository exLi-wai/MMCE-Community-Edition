package com.lw.modularmachine.machine.selection;

import net.minecraft.core.BlockPos;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Internal client screen hook; shared item code never loads client GUI classes.
 */
public final class RangedConstructToolActions {

    private static Consumer<BlockPos> clientUse = ignored -> {};

    private RangedConstructToolActions() {}

    public static void setClientUse(Consumer<BlockPos> value) {
        clientUse = Objects.requireNonNull(value);
    }

    public static void useClient(@Nullable BlockPos position) {
        clientUse.accept(position == null ? null : position.immutable());
    }
}
