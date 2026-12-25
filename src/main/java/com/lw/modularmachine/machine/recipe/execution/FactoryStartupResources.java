package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity.StartCostLease;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;

import java.util.ArrayList;
import java.util.List;

/**
 * Factory phase order, run authorization and post-commit notifications.
 */
final class FactoryStartupResources {

    private final FactoryControllerBlockEntity factory;
    private final String threadId;
    private RecipeResourceExecutionRegistry.Prepared additionalResources;
    private final List<StartCostLease> upgradeLeases = new ArrayList<>();
    private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
    final RecipeStartupInputs inputs = new RecipeStartupInputs(transaction);
    private final RecipeResourceTransaction.Phase additionalResourcePhase;

    FactoryStartupResources(FactoryControllerBlockEntity factory, String threadId) {
        this.factory = factory;
        this.threadId = threadId;
        transaction.phase().track(upgradeLeases, StartCostLease::resolve);
        additionalResourcePhase = transaction.phase();
        transaction.phase().enlist(commit -> factory.runState().finishRunStart(threadId, commit));
    }

    List<StartCostLease> upgradeLeases() {
        return upgradeLeases;
    }

    void enlistAdditional(RecipeResourceExecutionRegistry.Prepared prepared) {
        additionalResources = prepared;
        additionalResourcePhase.enlist(prepared);
    }

    void resolve(boolean committed) {
        transaction.resolve(committed);
    }

    /** Called only after all resource phases resolve successfully. */
    void publishCommitted() {
        inputs.patterns.publish();
        additionalResources.publish();
        factory.setChanged();
        UpgradeStartCosts.publish(factory, upgradeLeases);
        UpgradeLifecyclePublisher.recipeStarted(factory, threadId, factory.runSet(threadId).runs());
        inputs.publishHatches();
    }
}
