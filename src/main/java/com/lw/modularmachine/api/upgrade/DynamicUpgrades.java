package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.machine.upgrade.DynamicUpgradeHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalog;
import com.lw.modularmachine.machine.upgrade.UpgradeDataSnapshots;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/** Dynamic upgrade registration and immutable callback data. */
public final class DynamicUpgrades {

    /**
     * Return the contribution of the entire stack. Retain the ratios from
     * baseEffect when unchanged. The int fraction accessors are only usable when
     * fitsFraction() is true and lose untruncated source information.
     */
    @FunctionalInterface
    public interface Evaluator {

        UpgradeEntry evaluate(Context context);
    }

    public record Context(
                          ResourceLocation definitionId,
                          ResourceLocation itemId,
                          ResourceLocation machine,
                          BlockPos busPosition,
                          int slot,
                          int count,
                          long epoch,
                          UpgradeEntry baseEffect,
                          CompoundTag itemData,
                          CompoundTag busData) {

        public Context(ResourceLocation definitionId, ResourceLocation itemId, ResourceLocation machine, BlockPos busPosition, int slot, int count, long epoch, UpgradeEntry baseEffect, CompoundTag itemData) {
            this(definitionId, itemId, machine, busPosition, slot, count, epoch, baseEffect, itemData, new CompoundTag());
        }

        public Context {
            Objects.requireNonNull(definitionId, "definitionId");
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(busPosition, "busPosition");
            Objects.requireNonNull(baseEffect, "baseEffect");
            Objects.requireNonNull(itemData, "itemData");
            if (slot < 0 || slot >= UpgradeCatalog.MAX_SLOTS || count < 1 || epoch < 0) {
                throw new IllegalArgumentException("Invalid dynamic upgrade context");
            }
            busPosition = busPosition.immutable();
            itemData = itemData.copy();
            busData = UpgradeDataSnapshots.copy(busData);
        }

        @Override
        public CompoundTag itemData() {
            return itemData.copy();
        }

        @Override
        public CompoundTag busData() {
            return busData.copy();
        }
    }

    private DynamicUpgrades() {}

    public static void register(ResourceLocation id, Evaluator handler) {
        DynamicUpgradeHandlers.register(id, handler);
    }

    public static void remove(ResourceLocation id) {
        DynamicUpgradeHandlers.remove(id);
    }

    public static void invalidate(ResourceLocation id) {
        DynamicUpgradeHandlers.invalidate(id);
    }

    public static boolean isRegistered(ResourceLocation id) {
        return DynamicUpgradeHandlers.isRegistered(id);
    }
}
