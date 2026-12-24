package com.lw.modularmachine.integration.ae2;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;

import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IManagedGridNode;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * One connection's live AE node and retained state between loads.
 */
final class Ae2ConnectionNode {

    private static final String NODE_TAG = "node";
    private static final String OWNER_TAG = "owner_id";
    private final BlockEntity host;
    private IManagedGridNode node;
    private CompoundTag retained = new CompoundTag();
    private int owningPlayerId = -1;
    private boolean loaded;
    private long lifecycle;

    Ae2ConnectionNode(BlockEntity host) {
        this.host = host;
    }

    boolean loaded() {
        return loaded;
    }

    IManagedGridNode managed() {
        return node;
    }

    <T> IManagedGridNode configure(T owner, IGridNodeListener<T> listener) {
        return GridHelper.createManagedNode(owner, listener).setTagName(NODE_TAG).setInWorldNode(true)
                .setFlags(GridFlags.REQUIRE_CHANNEL).setExposedOnSides(EnumSet.allOf(Direction.class)).setIdlePowerUsage(1.0D)
                .setVisualRepresentation(host.getBlockState().getBlock());
    }

    void onLoad(BooleanSupplier current, Supplier<IManagedGridNode> factory, @Nullable Runnable afterCreate) {
        loaded = true;
        long expected = ++lifecycle;
        GridHelper.onFirstTick(host, ignored -> {
            if (expected != lifecycle || !current.getAsBoolean() || node != null) {
                return;
            }
            node = factory.get();
            node.loadFromNBT(retained.copy());
            node.create(host.getLevel(), host.getBlockPos());
            if (owningPlayerId >= 0) {
                node.setOwningPlayerId(owningPlayerId);
            }
            if (afterCreate != null) {
                afterCreate.run();
            }
        });
    }

    void destroy() {
        loaded = false;
        lifecycle++;
        if (node != null) {
            retained = new CompoundTag();
            node.saveToNBT(retained);
            if (node.getNode() != null) {
                owningPlayerId = node.getNode().getOwningPlayerId();
            }
            node.destroy();
            node = null;
        }
    }

    void setOwningPlayer(ServerPlayer player) {
        owningPlayerId = IPlayerRegistry.getPlayerId(player);
        if (node != null) {
            node.setOwningPlayerId(owningPlayerId);
        }
        host.setChanged();
    }

    void load(CompoundTag tag, String liveNodeError) {
        if (node != null) {
            throw new IllegalStateException(liveNodeError);
        }
        retained = tag.copy();
        owningPlayerId = tag.contains(OWNER_TAG, Tag.TAG_INT) ? tag.getInt(OWNER_TAG) : -1;
    }

    void save(CompoundTag tag) {
        if (node != null) {
            node.saveToNBT(tag);
        } else if (retained.contains(NODE_TAG, Tag.TAG_COMPOUND)) {
            tag.put(NODE_TAG, retained.getCompound(NODE_TAG).copy());
        }
        int owner = node != null && node.getNode() != null ? node.getNode().getOwningPlayerId() : owningPlayerId;
        if (owner >= 0) {
            tag.putInt(OWNER_TAG, owner);
        }
    }
}
