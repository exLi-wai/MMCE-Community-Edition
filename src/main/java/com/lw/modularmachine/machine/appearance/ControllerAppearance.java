package com.lw.modularmachine.machine.appearance;

import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;

import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Internal common controller appearance mapping and server-owned publication.
 */
public final class ControllerAppearance {

    public static final BooleanProperty FORMED = BooleanProperty.create("formed");
    public static final BooleanProperty HIDDEN = BooleanProperty.create("hidden");
    public static final EnumProperty<ControllerAppearanceState> APPEARANCE = EnumProperty
            .create("appearance", ControllerAppearanceState.class);

    private static volatile ToIntFunction<ResourceLocation> clientColor = DedicatedControllerCatalog::color;

    private ControllerAppearance() {}

    public static void setClientColorLookup(ToIntFunction<ResourceLocation> lookup) {
        clientColor = lookup;
    }

    public static int color(ResourceLocation id, Level level) {
        if (level != null && level.isClientSide) {
            return clientColor.applyAsInt(id);
        }
        var definition = StructureService.definition(id);
        return definition == null ? DedicatedControllerCatalog.color(id) : definition.color();
    }

    public static int comparatorSignal(BlockState state) {
        if (!state.getValue(FORMED)) {
            return 0;
        }
        return state.getValue(APPEARANCE) == ControllerAppearanceState.RUNNING ? 15 : 1;
    }

    public static ControllerAppearanceState ordinary(VerificationState verification, boolean hasRun, RecipeRunStatus result, boolean signalPaused, boolean transferred, ControllerAppearanceState idleAppearance) {
        if (verification != VerificationState.CONFIRMED) {
            return ControllerAppearanceState.UNFORMED;
        }
        if (result == RecipeRunStatus.UPGRADE_CONFLICT || result == RecipeRunStatus.UPGRADE_ERROR || hasRun && result == RecipeRunStatus.ERROR) {
            return ControllerAppearanceState.ERROR;
        }
        if (signalPaused) {
            return ControllerAppearanceState.PAUSED;
        }
        if (!hasRun) {
            return transferred ? ControllerAppearanceState.RUNNING : idleAppearance;
        }

        return switch (result) {
            case ADVANCED, WAITING_TICK -> ControllerAppearanceState.RUNNING;
            case ERROR, UPGRADE_CONFLICT, UPGRADE_ERROR -> ControllerAppearanceState.ERROR;
            default -> ControllerAppearanceState.PAUSED;
        };
    }

    public static ControllerAppearanceState factory(VerificationState verification, List<FactoryThreadState> threads, Map<String, FactoryRunSet> runs, boolean sourcesValid) {
        if (verification != VerificationState.CONFIRMED) {
            return ControllerAppearanceState.UNFORMED;
        }
        boolean enabled = false;
        boolean disabled = false;
        boolean paused = false;
        boolean error = !sourcesValid;
        for (var thread : threads) {
            if (!thread.enabled()) {
                disabled = true;
                continue;
            }
            enabled = true;
            var runSet = runs.get(thread.threadId());
            if (thread.state() == FactoryThreadState.State.RUNNING && thread.reason() == FactoryThreadState.Reason.NONE && runSet != null && !runSet.runs().isEmpty()) {
                return ControllerAppearanceState.RUNNING;
            }
            if (thread.state() == FactoryThreadState.State.INVALID || failure(thread.reason())) {
                error = true;
            } else if (thread.state() == FactoryThreadState.State.BLOCKED || waiting(thread.reason()) || runSet != null && !runSet.runs().isEmpty()) {
                paused = true;
            }
        }
        if (error) {
            return ControllerAppearanceState.ERROR;
        }
        if (paused || !enabled && disabled) {
            return ControllerAppearanceState.PAUSED;
        }

        return ControllerAppearanceState.FORMED;
    }

    private static boolean failure(FactoryThreadState.Reason reason) {
        return reason.lockFailure() || switch (reason) {
            case CONTROLLER_UNAVAILABLE, CHECK_ERROR, UPGRADE_CONFLICT, UPGRADE_ERROR -> true;
            default -> false;
        };
    }

    private static boolean waiting(FactoryThreadState.Reason reason) {
        return switch (reason) {
            case INPUT_MISSING, OUTPUT_BLOCKED, WAITING_ENERGY, WAITING_FLUID, STALE_RESOURCES, UPGRADE_COST_MISSING, WAITING_UPGRADE_COST, OUTPUT_PLANNING, UPGRADE_DATA_PENDING, THREAD_LIMIT, RESOURCE_PLANNING -> true;
            default -> false;
        };
    }

    public static void sync(BlockEntity controller, boolean formed, boolean hidden, ControllerAppearanceState appearance) {
        if (!(controller.getLevel() instanceof ServerLevel level) || controller.isRemoved()) {
            return;
        }
        ServerThreadGuard.require(level, "Controller appearance updated");
        if (!level.hasChunkAt(controller.getBlockPos()) || level.getBlockEntity(controller.getBlockPos()) != controller) {
            return;
        }
        var state = level.getBlockState(controller.getBlockPos());
        if (!state.hasProperty(FORMED) || !state.hasProperty(HIDDEN) || !state.hasProperty(APPEARANCE)) {
            return;
        }
        var next = state.setValue(FORMED, formed).setValue(HIDDEN, hidden).setValue(APPEARANCE, appearance);
        if (controller instanceof StructureService.StructureSubject subject) {
            StructureService.updateWorkingComponents(subject, appearance == ControllerAppearanceState.RUNNING);
        }
        if (next != state && level.setBlock(controller.getBlockPos(), next, 2) && comparatorSignal(next) != comparatorSignal(state)) {
            level.updateNeighbourForOutputSignal(controller.getBlockPos(), next.getBlock());
        }
    }
}
