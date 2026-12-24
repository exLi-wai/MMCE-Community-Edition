package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;

import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Immutable independent logical recipe-thread state owned by a factory
 * controller.
 */
public record FactoryThreadState(
                                 String threadId,
                                 ResourceLocation machineId,
                                 ResourceLocation lockedRecipe,
                                 boolean enabled,
                                 int priority,
                                 int parallelIntent,
                                 long upgradeRevision,
                                 State state,
                                 Reason reason,
                                 long revision,
                                 UpgradeSnapshot upgradeSnapshot,
                                 boolean upgradeActive) {

    private static final UpgradeSnapshot INITIAL = UpgradeSnapshot.identity(0);
    public static final int MIN_PRIORITY = -100_000;
    public static final int MAX_PRIORITY = 100_000;

    /**
     * Explicitly supplied snapshots are installed sources, except for the initial
     * identity.
     */
    public FactoryThreadState(String threadId, ResourceLocation machineId, ResourceLocation lockedRecipe, boolean enabled, int priority, int parallelIntent, long upgradeRevision, State state, Reason reason, long revision, UpgradeSnapshot upgradeSnapshot) {
        this(threadId, machineId, lockedRecipe, enabled, priority, parallelIntent, upgradeRevision, state, reason, revision,
                upgradeSnapshot, !INITIAL.equals(upgradeSnapshot));
    }

    public FactoryThreadState {
        if (threadId == null || !RecipeExecutionOptions.validThreadName(threadId) || machineId == null || priority < MIN_PRIORITY || priority > MAX_PRIORITY || parallelIntent < 1 || upgradeRevision < 0 || revision < 0 || upgradeSnapshot == null || !upgradeActive && upgradeSnapshot.parallelLimit() != 1 || upgradeSnapshot.revision() != upgradeRevision || state == null || reason == null) {
            throw new IllegalArgumentException("Invalid factory thread state");
        }
    }

    /**
     * Only the installed source supplies a base. The thread ceiling cannot grant
     * capacity.
     */
    public int parallelLimit() {
        return upgradeSnapshot.parallelLimit();
    }

    public FactoryThreadState withState(State next, Reason nextReason) {
        if (next == state && nextReason == reason) {
            return this;
        }
        return new FactoryThreadState(
                threadId,
                machineId,
                lockedRecipe,
                enabled,
                priority,
                parallelIntent,
                upgradeRevision,
                next,
                nextReason,
                revision + 1,
                upgradeSnapshot,
                upgradeActive);
    }

    public FactoryThreadState withEnabled(boolean nextEnabled) {
        if (nextEnabled == enabled) {
            return this;
        }
        return new FactoryThreadState(
                threadId,
                machineId,
                lockedRecipe,
                nextEnabled,
                priority,
                parallelIntent,
                upgradeRevision,
                state,
                reason,
                revision + 1,
                upgradeSnapshot,
                upgradeActive);
    }

    public FactoryThreadState withPriority(int nextPriority) {
        if (nextPriority == priority) {
            return this;
        }

        return new FactoryThreadState(
                threadId,
                machineId,
                lockedRecipe,
                enabled,
                nextPriority,
                parallelIntent,
                upgradeRevision,
                state,
                reason,
                Math.incrementExact(revision),
                upgradeSnapshot,
                upgradeActive);
    }

    public FactoryThreadState withLockedRecipe(ResourceLocation nextRecipe) {
        if (Objects.equals(nextRecipe, lockedRecipe)) {
            return this;
        }
        return new FactoryThreadState(
                threadId,
                machineId,
                nextRecipe,
                enabled,
                priority,
                parallelIntent,
                upgradeRevision,
                State.IDLE,
                Reason.NONE,
                revision + 1,
                upgradeSnapshot,
                upgradeActive);
    }

    public FactoryThreadState withParallelLimit(int nextLimit, long expectedUpgradeRevision) {
        if (nextLimit < 1 || expectedUpgradeRevision != upgradeRevision) {
            throw new IllegalArgumentException("Invalid factory parallel intent or stale upgrade revision");
        }
        if (nextLimit == parallelIntent) {
            return this;
        }
        return new FactoryThreadState(
                threadId,
                machineId,
                lockedRecipe,
                enabled,
                priority,
                nextLimit,
                upgradeRevision,
                State.IDLE,
                Reason.NONE,
                Math.incrementExact(revision),
                upgradeSnapshot,
                upgradeActive);
    }

    public FactoryThreadState withUpgradeSnapshot(UpgradeSnapshot snapshot) {
        return withUpgradeSnapshot(snapshot, true);
    }

    public FactoryThreadState withUpgradeSnapshot(UpgradeSnapshot snapshot, boolean active) {
        if (snapshot == null || snapshot.revision() < upgradeRevision) {
            throw new IllegalArgumentException("Invalid factory upgrade snapshot revision");
        }
        if (snapshot.equals(upgradeSnapshot) && active == upgradeActive) {
            return this;
        }
        if (snapshot.revision() == upgradeRevision) {
            throw new IllegalArgumentException("Changed upgrade snapshot must advance its revision");
        }
        return new FactoryThreadState(
                threadId,
                machineId,
                lockedRecipe,
                enabled,
                priority,
                parallelIntent,
                snapshot.revision(),
                State.IDLE,
                Reason.NONE,
                revision + 1,
                snapshot,
                active);
    }

    public enum State {
        IDLE,
        WAITING,
        RUNNING,
        BLOCKED,
        INVALID
    }

    public enum Reason {

        NONE,
        STRUCTURE_PENDING,
        STRUCTURE_INVALID,
        NO_RECIPE,
        INPUT_MISSING,
        OUTPUT_BLOCKED,
        WAITING_ENERGY,
        WAITING_FLUID,
        WAITING_CHEMICAL,
        SEARCH_BUDGET,
        STALE_RESOURCES,
        LOCKED_RECIPE_MISSING,
        LOCKED_RECIPE_INVALID_ID,
        LOCKED_RECIPE_WRONG_MACHINE,
        LOCKED_RECIPE_CORE_DISALLOWED,
        LOCKED_RECIPE_WRONG_THREAD,
        CONTROLLER_UNAVAILABLE,
        CHECK_ERROR,
        OUTPUT_PLANNING,
        UPGRADE_COST_MISSING,
        UPGRADE_CONFLICT,
        WAITING_UPGRADE_COST,
        UPGRADE_ERROR,
        UPGRADE_DATA_PENDING,
        THREAD_LIMIT,
        MISSING_ITEM_INPUT,
        MISSING_ITEM_OUTPUT,
        MISSING_ENERGY_INPUT,
        MISSING_FLUID_INPUT,
        MISSING_FLUID_OUTPUT,
        MISSING_CHEMICAL_INPUT,
        MISSING_CHEMICAL_OUTPUT,
        MISSING_ENERGY_OUTPUT,
        WAITING_RESOURCE,
        MISSING_RESOURCE_INPUT,
        RESOURCE_PLANNING;

        public boolean lockFailure() {
            return switch (this) {
                case LOCKED_RECIPE_MISSING, LOCKED_RECIPE_INVALID_ID, LOCKED_RECIPE_WRONG_MACHINE, LOCKED_RECIPE_CORE_DISALLOWED, LOCKED_RECIPE_WRONG_THREAD -> true;
                default -> false;
            };
        }
    }
}
