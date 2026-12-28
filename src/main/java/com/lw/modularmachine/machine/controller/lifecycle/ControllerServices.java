package com.lw.modularmachine.machine.controller.lifecycle;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.MachineEventPublisher;
import com.lw.modularmachine.machine.controller.ProductionGate;
import com.lw.modularmachine.machine.controller.query.ControllerThreads;
import com.lw.modularmachine.machine.controller.script.ControllerScriptStateOwner;
import com.lw.modularmachine.machine.controller.script.ControllerVisualDataSync;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.command.ControllerCommandSubject;
import com.lw.modularmachine.machine.recipe.command.RecipeCommandService;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.PatternRunSources;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.UpgradeNotificationPublisher;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

/** Internal lifecycle adapter for services shared by both controller roles. */
public final class ControllerServices implements MachineComponent {

    public interface Host extends ControllerCommandSubject, ControllerScriptStateOwner, UpgradeBusOwner, PatternRunSources.Host, ProductionGate {

        ResourceLocation blueprintMachineId();

        ControllerThreads threadSnapshot();

        void refreshAppearanceState();

        void destroyMachine();

        void retireMachine();
    }

    private final Host owner;
    private final Runnable prepareMachineLoad;
    private TickSubscription appearance;
    private long machines, recipes, upgrades, checks, items, config;
    private boolean retired;

    public ControllerServices(Host owner, Runnable prepareMachineLoad) {
        this.owner = owner;
        this.prepareMachineLoad = prepareMachineLoad;
    }

    @Override
    public void onMachineLoad(MachineComponentManager manager) {
        retired = false;
        prepareMachineLoad.run();
        appearance = manager.subscription(this, MachineComponentManager.Stage.APPEARANCE);
        capturePublications((ServerLevel) owner.structureLevel());
        StructureService.register(owner);
        scheduleServices();
    }

    @Override
    public void onContextInvalidated() {
        PatternProductionService.invalidate(owner);
    }

    @Override
    public void onMachineRestored() {
        TickOutputWork.invalidate(owner);
        RecipeCommandService.unschedule(owner);
        StructureService.register(owner);
        scheduleServices();
    }

    private void scheduleServices() {
        RecipeCommandService.schedule(owner);
        ControllerVisualDataSync.schedule(owner);
        appearance.subscribeServerTick(20);
        appearance.wakeUp();
    }

    public boolean retired() {
        return retired;
    }

    /** A real platform load may reattach. A stale queued tick may not. */
    public boolean beginTick(MachineComponentManager manager, ServerLevel level) {
        if (owner.structureRemoved() || !level.hasChunkAt(owner.structurePosition()) || level.getBlockEntity(owner.structurePosition()) != owner) {
            return false;
        }
        if (!manager.loaded()) {
            manager.load();
        }
        if (manager.loaded() && capturePublications(level)) {
            manager.reload();
        }
        return manager.loaded();
    }

    private boolean capturePublications(ServerLevel level) {
        long machineEpoch = StructureService.definitionEpoch();
        long recipeRevision = MachineRecipeService.publicationRevision(level.getServer());
        long upgradeEpoch = UpgradeCatalogService.snapshot().epoch();
        long preparationEpoch = RecipePreparationHandlers.epoch();
        long itemEpoch = RecipeItemCallbackService.epoch();
        long configRevision = MachineConfig.revision();
        boolean changed = machines != machineEpoch || recipes != recipeRevision || upgrades != upgradeEpoch || checks != preparationEpoch || items != itemEpoch || config != configRevision;
        machines = machineEpoch;
        recipes = recipeRevision;
        upgrades = upgradeEpoch;
        checks = preparationEpoch;
        items = itemEpoch;
        config = configRevision;
        return changed;
    }

    /**
     * Registration remains the sole authority for both structure proofs.
     */
    public void observeStructure(MachineComponentManager manager, ServerLevel level) {
        var registration = owner.structureRegistration();
        var state = owner.verificationState();
        if (state == VerificationState.CONFIRMED && (registration == null || !registration.canCommit(level))) {
            state = VerificationState.PENDING;
        } else if (state == VerificationState.INVALID) {
            var failure = owner.verificationFailure();
            if (failure == VerificationFailure.CHUNK_UNAVAILABLE || failure == VerificationFailure.UNVERIFIED || failure == VerificationFailure.VERIFICATION_TIMEOUT) {
                state = VerificationState.PENDING;
            }
        }
        manager.observeStructure(state, registration == null ? -1 : registration.verifier.revision());
    }

    @Override
    public void onMachineReload() {
        PatternProductionService.invalidate(owner);
        appearanceChanged();
    }

    @Override
    public void onStructureFormed() {
        PatternProductionService.observe(owner);
        appearanceChanged();
    }

    @Override
    public void onStructurePending() {
        appearanceChanged();
    }

    @Override
    public void onStructureInvalidated() {
        PatternProductionService.invalidate(owner);
        appearanceChanged();
    }

    public void appearanceChanged() {
        if (appearance != null) {
            appearance.wakeUp();
        }
    }

    public void finishTick(long now) {
        if (appearance != null && appearance.claim(now)) {
            owner.refreshAppearanceState();
        }
    }

    /** Selection and placement may register a structure before the first onLoad. */
    public void retire(MachineComponentManager manager, boolean destroyed) {
        boolean beforeLoad = !manager.loaded() && !retired;
        retired = true;
        if (destroyed) {
            manager.destroy();
        } else {
            manager.unload();
        }
        if (beforeLoad && owner.structureLevel() instanceof ServerLevel) {
            onMachineUnload();
        }
    }

    @Override
    public void onMachineUnload() {
        retired = true;
        appearance = null;
        try {
            RecipeCommandService.unschedule(owner);
            ControllerVisualDataSync.remove(owner);
            MachineEventPublisher.forgetStructure(owner);
            UpgradeNotificationPublisher.forget(owner);
            TickOutputWork.forget(owner);
        } finally {
            try {
                PatternProductionService.invalidate(owner);
            } finally {
                StructureService.unregister(owner);
            }
        }
    }
}
