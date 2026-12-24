package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Registers read-only candidate checks over immutable recipe and upgrade data.
 */
public final class UpgradeRecipeChecks {

    @FunctionalInterface
    public interface Checker {

        Decision check(Context context, UpgradeEvents.Upgrade upgrade);
    }

    public enum Decision {
        ALLOW,
        REJECT
    }

    public record Context(
                          ResourceLocation machine,
                          ResourceLocation recipeId,
                          ResourceLocation dimension,
                          BlockPos controllerPosition,
                          String threadId,
                          long epoch,
                          UpgradeSnapshot upgrades,
                          CompoundTag recipeData) {

        public Context {
            Objects.requireNonNull(machine, "machine");
            Objects.requireNonNull(recipeId, "recipeId");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(controllerPosition, "controllerPosition");
            Objects.requireNonNull(threadId, "threadId");
            Objects.requireNonNull(upgrades, "upgrades");
            Objects.requireNonNull(recipeData, "recipeData");
            if (!RecipeExecutionOptions.validThreadName(threadId) || epoch < 0) {
                throw new IllegalArgumentException("Invalid recipe check context");
            }
            controllerPosition = controllerPosition.immutable();
            recipeData = recipeData.copy();
        }

        @Override
        public CompoundTag recipeData() {
            return recipeData.copy();
        }
    }

    private UpgradeRecipeChecks() {}

    public static void register(ResourceLocation id, Checker checker) {
        UpgradeRecipeCheckHandlers.register(id, checker);
    }

    public static void remove(ResourceLocation id) {
        UpgradeRecipeCheckHandlers.remove(id);
    }

    public static void invalidate(ResourceLocation id) {
        UpgradeRecipeCheckHandlers.invalidate(id);
    }

    public static boolean isRegistered(ResourceLocation id) {
        return UpgradeRecipeCheckHandlers.isRegistered(id);
    }
}
