package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.lifecycle.TickSubscription;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.execution.RecipeRunEngine;
import com.lw.modularmachine.machine.structure.StructureService;
import net.minecraft.server.level.ServerLevel;

/**
 * Ordinary paid-run, candidate search and legacy energy-transfer sequencing.
 */
public final class ControllerExecutionCoordinator implements MachineComponent {
  public interface Host {
    RecipeRunStatus advanceRun(RecipeRunEngine engine, ServerLevel server);
    void broadcastObserverStatus(ServerLevel server);
    void appearanceChanged();
    boolean canCommitProduction();
    StructureService.Registration registration();
  }
  private final ControllerRunState runState;
  private final ControllerRecipeSearch recipeSearch;
  private final ControllerEnergyTransfer energyTransfer;
  private final ControllerMetrics metrics;
  private final RecipeRunEngine recipeEngine = new RecipeRunEngine();
  private final Host host;
  private TickSubscription runTick;
  private boolean formed;
  private boolean signalPaused;

  public ControllerExecutionCoordinator(ControllerRunState runState, ControllerRecipeSearch recipeSearch, ControllerEnergyTransfer energyTransfer, ControllerMetrics metrics, Host host) {
    this.runState = runState;
    this.recipeSearch = recipeSearch;
    this.energyTransfer = energyTransfer;
    this.metrics = metrics;
    this.host = host;
  }

  @Override
  public void onMachineLoad(MachineComponentManager manager) {
    runTick = manager.subscription(this, MachineComponentManager.Stage.RUN);
  }

  @Override
  public void onContextInvalidated() {
    formed = false;
    recipeEngine.invalidate();
    energyTransfer.detach();
  }

  @Override
  public void onMachineRestored() {
    recipeEngine.restored();
  }

  @Override
  public void onStructureFormed() {
    formed = true;
    wakeOutput();
  }

  @Override
  public void onStructurePending() {
    formed = false;
    runTick.unsubscribe();
    if (runState.current() != null) {
      recipeEngine.pauseForStructure();
    }
  }

  @Override
  public void onStructureInvalidated() {
    onStructurePending();
    energyTransfer.detach();
  }

  @Override
  public void onMachineReload() {
    invalidate();
    wakeOutput();
  }

  @Override
  public void onMachineUnload() {
    runTick = null;
    formed = false;
    energyTransfer.detach();
    recipeEngine.restored();
  }

  public void wakeOutput() {
    if (runTick != null && runState.current() != null) {
      runTick.wakeUp();
    }
  }

  public void started() {
    recipeEngine.started();
    wakeOutput();
    host.appearanceChanged();
  }

  public void invalidate() {
    recipeEngine.invalidate();
  }
  public RecipeRunStatus status() {
    return recipeEngine.status();
  }

  public void beginTick() {
    if (energyTransfer.transferred()) {
      host.appearanceChanged();
    }
    energyTransfer.beginTick();
  }

  public void advance(ServerLevel server, boolean powered) {
    if (signalPaused != powered) {
      signalPaused = powered;
      host.appearanceChanged();
      if (!powered) {
        wakeOutput();
      }
    }
    long now = server.getGameTime();
    if (runState.current() != null) {
      if (!formed || powered) {
        if (recipeEngine.status() != RecipeRunStatus.PAUSED) {
          recipeEngine.pauseForStructure();
          host.appearanceChanged();
        }
        host.broadcastObserverStatus(server);
        return;
      }
      // Direct starts and restored runs also enter through the authoritative run
      // state.
      if (!recipeEngine.waitingForOutputSpace()) {
        runTick.subscribeServerTick(1);
      }
      if (!runTick.claim(now)) {
        host.broadcastObserverStatus(server);
        return;
      }
      long tickStarted = System.nanoTime();
      var runResult = host.advanceRun(recipeEngine, server);
      metrics.recordTick(System.nanoTime() - tickStarted, server.getServer().getTickCount());
      host.appearanceChanged();
      host.broadcastObserverStatus(server);
      if (runTick == null) {
        return;
      }
      if (runState.current() != null) {
        if (recipeEngine.waitingForOutputSpace()) {
          runTick.scheduleServerTick(now + RecipeRunEngine.OUTPUT_RECHECK_TICKS);
        }
        return;
      }
      runTick.unsubscribe();
      recipeSearch.wakeRetry(now);
      if (runResult != RecipeRunStatus.FINISHED) {
        return;
      }
      recipeEngine.acknowledgeFinish();
    }
    if (!formed || powered) {
      return;
    }
    var ticket = host.registration();
    if (ticket == null) {
      return;
    }
    long amount = ticket.pattern.definition.energyPerTick();
    if (amount <= 0) {
      if (recipeSearch.claim(now)) {
        if (host.canCommitProduction()) {
          recipeSearch.advance(now, server.getServer().getTickCount());
          host.appearanceChanged();
        } else {
          recipeSearch.wakeIdleRetry(now);
        }
      }
    } else if (host.canCommitProduction()) {
      recipeSearch.pauseForEnergyTransfer();
      energyTransfer.advance(server, ticket, amount);
      host.appearanceChanged();
    }
  }
}
