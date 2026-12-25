package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponentManager;
import com.lw.modularmachine.machine.controller.lifecycle.TickSubscription;
import com.lw.modularmachine.machine.recipe.RecipeCatalogRequest;
import com.lw.modularmachine.machine.recipe.execution.AtomicRecipeStarter.Result;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemPayments;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.execution.RepeatedAllocationFailureDiagnostics;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner.Status;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchInvalidation;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.core.BlockPos;

import java.util.Objects;

/**
 * Ordinary-controller search, start retries and idle diagnostics; does not own
 * paid runs.
 */
public final class ControllerRecipeSearch implements MachineComponent {

    private static final int RECIPE_RETRY_INITIAL = 5;
    private static final int RECIPE_RETRY_MAX = 80;
    private final Host host;
    private final ControllerMetrics metrics;
    private ControllerAppearanceState idleAppearance = ControllerAppearanceState.FORMED;
    private RecipeSearch recipeSearch;
    private RecipeSearch.IndexContinuation nextIndex;
    private RecipeStartPlan preparedRecipe;
    private TickSubscription searchTick;
    private long wakeRevision;
    private long searchRevision;
    private long recipeRetryAfter;
    private int recipeRetryInterval = RECIPE_RETRY_INITIAL;
    private String lastRecipeFailure;
    private final RepeatedAllocationFailureDiagnostics allocationFailureDiagnostics = new RepeatedAllocationFailureDiagnostics();
    private final RecipeCatalogRequest catalogRequest = new RecipeCatalogRequest();
    private RecipeCatalog searchCatalog;
    private RecipeRunStatus idleRecipeStatus = RecipeRunStatus.IDLE;

    public interface Host {

        RecipeCatalog catalog(RecipeCatalogRequest request);

        RecipeSearch beginSearch(RecipeCatalog catalog);

        default RecipeSearch beginSearch(RecipeCatalog catalog, RecipeSearch.IndexContinuation continuation) {
            return beginSearch(catalog);
        }

        void started();

        BlockPos position();
    }

    public ControllerRecipeSearch(Host host, ControllerMetrics metrics) {
        this.host = Objects.requireNonNull(host, "host");
        this.metrics = metrics;
    }

    @Override
    public void onMachineLoad(MachineComponentManager manager) {
        searchTick = manager.subscription(this, MachineComponentManager.Stage.SEARCH);
        wakeRetry(0);
    }

    @Override
    public void onContextInvalidated() {
        invalidate();
        idleAppearance = ControllerAppearanceState.FORMED;
        idleRecipeStatus = RecipeRunStatus.IDLE;
        wakeRetry(0);
    }

    @Override
    public void onMachineReload() {
        invalidate();
        wakeRetry(0);
    }

    @Override
    public void onStructurePending() {
        // A missing remote chunk can suspend visits indefinitely. An existing
        // search keeps its cursor and revalidates after the structure reforms.
        pauseCatalog();
    }

    void pauseCatalog() {
        catalogRequest.close();
    }

    @Override
    public void onStructureFormed() {
        wakeRetry(0);
    }

    @Override
    public void onStructureInvalidated() {
        invalidate();
        searchTick.unsubscribe();
    }

    @Override
    public void onMachineUnload() {
        searchTick = null;
        invalidate();
    }

    boolean claim(long now) {
        return searchTick != null && searchTick.claim(now);
    }

    public ControllerAppearanceState idleAppearance() {
        return idleAppearance;
    }

    public RecipeRunStatus idleStatus() {
        return idleRecipeStatus;
    }

    private void closeSearch() {
        if (recipeSearch != null) {
            recipeSearch.close();
            recipeSearch = null;
        }
    }

    public void invalidate() {
        catalogRequest.close();
        closeSearch();
        nextIndex = null;
        preparedRecipe = null;
        allocationFailureDiagnostics.reset();
        searchCatalog = null;
    }

    public void advance(long now, int serverTick) {
        if (now < recipeRetryAfter) {
            if (searchTick != null) {
                searchTick.scheduleServerTick(recipeRetryAfter);
            }
            return;
        }
        if (recipeSearch == null) {
            searchRevision = wakeRevision;
        }
        try {
            advanceRecipe(now, serverTick);
        } catch (RuntimeException failure) {
            if ((failure instanceof UpgradeRecipeCheckHandlers.StaleException || failure instanceof RecipeSearchInvalidation) && recipeSearch != null && recipeSearch.retrySelectedResources()) {
                preparedRecipe = null;
                wakeRetry(now);
                return;
            }
            if (failure instanceof RecipeItemPayments.InconclusiveAllocationException inconclusive && recipeSearch != null && recipeSearch.retainAllocationFailure(inconclusive)) {
                allocationFailureDiagnostics.reset();
                preparedRecipe = null;
                idleRecipeStatus = RecipeRunStatus.IDLE;
                idleAppearance = ControllerAppearanceState.ERROR;
                backoffRecipeRetry(now);
                if (!failure.toString().equals(lastRecipeFailure)) {
                    lastRecipeFailure = failure.toString();
                    ModularMachine.LOGGER
                            .warn("Ordinary recipe allocation is inconclusive at {}: {}", host.position(), failure.getMessage());
                }
                return;
            }
            if (failure instanceof RecipeItemPayments.InconclusiveAllocationException inconclusive && !inconclusive.retainable()) {
                closeSearch();
                preparedRecipe = null;
                idleRecipeStatus = RecipeRunStatus.IDLE;
                idleAppearance = ControllerAppearanceState.ERROR;
                recordAllocationFailure(inconclusive);
                backoffRecipeRetry(now);
                return;
            }
            boolean stale = failure instanceof RecipeSearchInvalidation || failure instanceof UpgradeRecipeCheckHandlers.StaleException;
            var interrupted = stale && recipeSearch != null ? recipeSearch.interruptedIndex() : null;
            if (interrupted != null) {
                nextIndex = interrupted;
                closeSearch();
                preparedRecipe = null;
                allocationFailureDiagnostics.reset();
            } else {
                invalidate();
            }
            if (stale) {
                idleAppearance = ControllerAppearanceState.PAUSED;
                wakeRetry(now);
                if (!failure.toString().equals(lastRecipeFailure)) {
                    lastRecipeFailure = failure.toString();
                    ModularMachine.LOGGER
                            .debug("Recipe search lost its first proof at {}: {}", host.position(), failure.getMessage());
                }
                return;
            }
            idleAppearance = ControllerAppearanceState.ERROR;
            backoffRecipeRetry(now);
            if (!failure.toString().equals(lastRecipeFailure)) {
                lastRecipeFailure = failure.toString();
                ModularMachine.LOGGER.warn("Ordinary recipe preparation failed at {}", host.position(), failure);
            }
        } finally {
            // A change on an earlier slice of this pass also supersedes a later miss.
            if (wakeRevision != searchRevision && recipeRetryAfter > now) {
                searchRevision = wakeRevision;
                wakeRetry(now);
            }
            if (searchTick != null) {
                if (recipeRetryAfter > now) {
                    searchTick.scheduleServerTick(recipeRetryAfter);
                } else {
                    searchTick.subscribeServerTick(1);
                }
            }
        }
    }

    private void advanceRecipe(long now, int serverTick) {
        long started = System.nanoTime();
        if (recipeSearch != null && !recipeSearch.dependenciesCurrent()) {
            // A selected unpaid plan can lose only its live resource witness (for
            // example, a quantity/stock change). Let the search rebuild that
            // resource preparation while retaining its catalog cursor. Only a
            // search-context/identity failure is allowed to close the whole search.
            if (recipeSearch.retrySelectedResources()) {
                preparedRecipe = null;
                wakeRetry(now);
                return;
            }
            recordSearchInvalidation(recipeSearch.invalidation());
            nextIndex = recipeSearch.interruptedIndex();
            closeSearch();
            preparedRecipe = null;
            wakeRetry(now);
        }
        if (recipeSearch == null) {
            idleRecipeStatus = RecipeRunStatus.IDLE;
            var catalog = host.catalog(catalogRequest);
            if (searchCatalog != catalog) {
                allocationFailureDiagnostics.reset();
                nextIndex = null;
                searchCatalog = catalog;
            }
            if (catalog == null) {
                idleAppearance = ControllerAppearanceState.PAUSED;
                if (catalogRequest.preparing()) {
                    wakeRetry(now);
                } else {
                    backoffRecipeRetry(now);
                }
                return;
            }
            if (catalog.recipes().candidates().isEmpty()) {
                // A published empty catalog cannot become productive through inventory IO.
                idleAppearance = ControllerAppearanceState.FORMED;
                recipeRetryAfter = Long.MAX_VALUE;
                return;
            }
            try {
                var saved = nextIndex;
                nextIndex = null;
                recipeSearch = saved == null ? host.beginSearch(catalog) : host.beginSearch(catalog, saved);
            } catch (RuntimeException failure) {
                metrics.recordSearch(System.nanoTime() - started, serverTick);
                throw failure;
            }
            if (recipeSearch == null) {
                metrics.recordSearch(System.nanoTime() - started, serverTick);
                idleAppearance = ControllerAppearanceState.PAUSED;
                backoffRecipeRetry(now);
                return;
            }
            if (idleAppearance == ControllerAppearanceState.ERROR) {
                idleAppearance = ControllerAppearanceState.PAUSED;
            }
        }
        int startBudget = MachineConfig.RECIPE_OUTPUT_WORK.get();
        if (preparedRecipe == null) {
            RecipeSearch.Result result;
            try {
                result = recipeSearch.advance(startBudget, RecipeSearch.tickDeadline(started));
            } finally {
                metrics.recordSearch(System.nanoTime() - started, serverTick);
            }
            if (result.status() == Status.BUDGET_EXHAUSTED) {
                return;
            }
            if (result.status() == Status.NO_MATCH) {
                allocationFailureDiagnostics.reset();
                idleAppearance = ControllerAppearanceState.PAUSED;
                idleRecipeStatus = recipeSearch.missingResource().map(RecipeResourceRequirements::ordinaryResult)
                        .orElse(RecipeRunStatus.IDLE);
                boolean changed = recipeSearch.resourcesChangedAtCompletion();
                nextIndex = recipeSearch.indexContinuation();
                closeSearch();
                if (changed) {
                    wakeRetry(now);
                } else {
                    backoffRecipeRetry(now);
                }
                return;
            }
            preparedRecipe = result.plan().orElseThrow();
            startBudget -= result.workUsed();
        }
        var startingSearch = recipeSearch;
        var result = preparedRecipe.start(startBudget);
        idleRecipeStatus = RecipeRunStatus.IDLE;
        idleAppearance = result == Result.FAILED ? ControllerAppearanceState.ERROR : ControllerAppearanceState.PAUSED;
        if (result.committed()) {
            if (recipeSearch == startingSearch) {
                nextIndex = startingSearch.afterStart();
                closeSearch();
                preparedRecipe = null;
            }
            host.started();
            wakeRetry(now);
            return;
        }
        if (recipeSearch != startingSearch) {
            return;
        }
        if (result == Result.CHECK_REJECTED && recipeSearch.rejectSelected(preparedRecipe)) {
            preparedRecipe = null;
            wakeRetry(now);
            return;
        }
        if (result == Result.STALE && recipeSearch.retrySelectedResources(preparedRecipe)) {
            preparedRecipe = null;
            wakeRetry(now);
            return;
        }
        if (result != Result.BUSY) {
            allocationFailureDiagnostics.reset();
            if (result == Result.STALE) {
                if (preparedRecipe.selectionSuperseded()) {
                    nextIndex = recipeSearch.indexContinuation();
                }
                var failure = "start result stale: " + preparedRecipe.sourceInvalidation().orElse(null);
                if (!failure.equals(lastRecipeFailure)) {
                    lastRecipeFailure = failure;
                    ModularMachine.LOGGER.debug("Ordinary recipe start lost its first proof at {}: {}", host.position(), failure);
                }
            }
            closeSearch();
            preparedRecipe = null;
            if (result == Result.STALE) {
                wakeRetry(now);
            } else {
                backoffRecipeRetry(now);
            }
        }
    }

    public void wakeRetry(long now) {
        recipeRetryInterval = RECIPE_RETRY_INITIAL;
        recipeRetryAfter = now;
        if (searchTick != null) {
            searchTick.wakeUp();
        }
        allocationFailureDiagnostics.reset();
    }

    public void wakeScriptChecks(long now) {
        if (searchCatalog != null && searchCatalog.requiresScriptData(null)) {
            wakeIdleRetry(now);
        }
    }

    public void wakeIdleRetry(long now, HatchKind kind) {
        if (RecipeSearch.wakesOnHatchChange(searchCatalog, kind)) {
            wakeIdleRetry(now);
        }
    }

    public void wakeIdleRetry(long now) {
        if (recipeRetryAfter == Long.MAX_VALUE) {
            return;
        }
        wakeRevision++;
        if (searchTick != null) {
            searchTick.wakeUp();
        }
        allocationFailureDiagnostics.reset();
        if (recipeRetryAfter > now) {
            wakeRetry(now);
        }
    }

    private void backoffRecipeRetry(long now) {
        recipeRetryAfter = now + recipeRetryInterval;
        recipeRetryInterval = Math.min(RECIPE_RETRY_MAX, recipeRetryInterval << 1);
    }

    private void recordSearchInvalidation(RecipeSearchInvalidation failure) {
        if (!failure.toString().equals(lastRecipeFailure)) {
            lastRecipeFailure = failure.toString();
            ModularMachine.LOGGER
                    .debug("Ordinary recipe search lost its first proof at {}: {}", host.position(), failure.getMessage());
        }
    }

    private void recordAllocationFailure(RecipeItemPayments.InconclusiveAllocationException failure) {
        var update = allocationFailureDiagnostics.record(failure);
        if (update.attempts() == 1) {
            ModularMachine.LOGGER.warn(
                    "Ordinary recipe item allocation is inconclusive at {} (attempt {}): {}",
                    host.position(),
                    update.attempts(),
                    failure.getMessage());
        } else if (update.logRepeatedFailure()) {
            ModularMachine.LOGGER.warn(
                    "Ordinary recipe item allocation remains inconclusive at {} after {} attempts: {}",
                    host.position(),
                    update.attempts(),
                    failure.getMessage());
        }
    }
}
