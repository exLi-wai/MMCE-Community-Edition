package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.upgrade.UpgradeDataSnapshots;
import com.lw.modularmachine.machine.upgrade.UpgradeItemDataHandlers;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.Objects;

/** Controlled startup item-data proposals and registration. */
public final class UpgradeItemData {

    public static final String DATA_KEY = "mmcece:upgrade_data";
    public static final int MAX_BYTES = 16_384;
    public static final int MAX_TAGS = 1024;
    public static final int MAX_DEPTH = 32;

    @FunctionalInterface
    public interface Preparer {

        Update prepare(Context context, UpgradeEvents.Upgrade upgrade, CompoundTag currentData);
    }

    public record Context(
                          ResourceLocation machine,
                          ResourceLocation recipeId,
                          ResourceLocation dimension,
                          BlockPos controllerPosition,
                          String threadId,
                          int instances,
                          long epoch,
                          UpgradeSnapshot upgrades) {

        public Context {
            Objects.requireNonNull(machine, "machine");
            Objects.requireNonNull(recipeId, "recipeId");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(controllerPosition, "controllerPosition");
            Objects.requireNonNull(threadId, "threadId");
            Objects.requireNonNull(upgrades, "upgrades");
            if (!RecipeExecutionOptions.validThreadName(threadId) || instances < 1 || epoch < 0) {
                throw new IllegalArgumentException("Invalid upgrade data preparation context");
            }
            controllerPosition = controllerPosition.immutable();
        }
    }

    public record Update(CompoundTag data) {

        public Update {
            data = UpgradeDataSnapshots.copy(data);
        }

        @Override
        public CompoundTag data() {
            return data.copy();
        }
    }

    private UpgradeItemData() {}

    public static void register(ResourceLocation id, Preparer handler) {
        UpgradeItemDataHandlers.register(id, handler);
    }

    public static void remove(ResourceLocation id) {
        UpgradeItemDataHandlers.remove(id);
    }

    public static void invalidate(ResourceLocation id) {
        UpgradeItemDataHandlers.invalidate(id);
    }

    public static boolean isRegistered(ResourceLocation id) {
        return UpgradeItemDataHandlers.isRegistered(id);
    }

    public static CompoundTag read(ItemStack stack) {
        return UpgradeItemDataHandlers.read(stack);
    }
}
