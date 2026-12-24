package com.lw.modularmachine.machine.factory;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.ResourcePortHost;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.RecipeCatalogRequest;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.execution.FactoryParallelStarter;
import com.lw.modularmachine.machine.recipe.execution.FactoryRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.RecipeInputMiss;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemPayments;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.execution.RepeatedAllocationFailureDiagnostics;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchInvalidation;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Owns bounded factory searches and retry state; paid runs and scheduler stay
 * with their owners.
 */
public final class FactorySearchCoordinator {

    private static final int SEARCH_RETRY_INITIAL = 5;
    private static final int SEARCH_RETRY_MAX = 80;
    private final FactoryThreadConfiguration threadConfiguration;
    private final Host host;

    private record Attempt(RecipeSearch search, long inputRevision, long wakeRevision) {}

    private final Map<String, RecipeCatalogRequest> catalogRequests = new HashMap<>();
    private final Map<String, Attempt> searches = new HashMap<>();
    private final Map<String, RecipeSearch.LockedRestart> lockedRestarts = new HashMap<>();
    private final Map<String, RecipeSearch.IndexContinuation> indexContinuations = new HashMap<>();
    private final Map<String, RecipeInputMiss> missingInputs = new HashMap<>();
    private final Retries retries = new Retries();
    private Runnable scheduleChanged;
    private boolean wakePending;
    private boolean suspended;
    // Targeted invalidation can arrive from capture before searches contains the
    // attempt.
    private String openingThread;
    private long wakeRevision;
    private long inputRevision;
    private long checkEpoch = Long.MIN_VALUE;
    private final Map<String, String> searchInvalidations = new HashMap<>();
    private final Map<String, RepeatedAllocationFailureDiagnostics> allocationFailureDiagnostics = new HashMap<>();
    private RecipeCatalog searchCatalog;

    public interface Host {

        boolean available();

        long gameTime();

        boolean hasRuns(String threadId);

        boolean startAllowed(String threadId);

        RecipeSearch beginSearch(String threadId, RecipeCatalog catalog, Set<String> allowed, RecipeSearch.LockedRestart restart, RecipeSearch.IndexContinuation continuation, RecipeCatalogRequest request);

        int parallelLimit(String threadId);

        int maximumUpgradeRuns();

        MachineRecipe definitionForStart(RecipeStartPlan plan);

        FactoryRecipeStarter.Result startSingle(String threadId, RecipeStartPlan plan, int workBudget);

        FactoryParallelStarter.Result startParallel(String threadId, RecipeStartPlan plan, int count, int workBudget);
    }

    public FactorySearchCoordinator(FactoryThreadConfiguration threadConfiguration, Host host) {
        this.threadConfiguration = Objects.requireNonNull(threadConfiguration, "threadConfiguration");
        this.host = Objects.requireNonNull(host, "host");
    }

    /**
     * Internal server-thread signal. Replace the single listener (null detaches
     * it). The listener may schedule a visit, never run one inline.
     */
    public void onScheduleChanged(Runnable wake) {
        scheduleChanged = wake;
        wakePending = false;
    }

    private void signalChange() {
        if (!wakePending && scheduleChanged != null) {
            wakePending = true;
            scheduleChanged.run();
        }
    }

    /**
     * Recheck admission in fair order without disturbing resource waits or cursors.
     */
    public void eligibilityChanged() {
        suspended = false;
        retries.unpark();
        signalChange();
    }

    /**
     * Absolute game time for the next fair window. Unvisited channels, unfinished
     * work and expired checks remain due. Reading the new schedule acknowledges the
     * notification even when admission gates postpone the next visit.
     */
    public long nextSearchTick(long now) {
        wakePending = false;
        return suspended ? Long.MAX_VALUE : retries.nextTick(threadConfiguration.scheduler().channels().size(), now);
    }

    public void advance(RecipeCatalog catalog, ControllerMetrics metrics, long serverTick) {
        wakePending = false;
        if (!host.available() || catalog == null || catalog.recipes().size() == 0) {
            clearSearches();
            suspended = true;
            return;
        }
        suspended = false;
        long epoch = UpgradeCatalogService.snapshot().epoch();
        if (searchCatalog != catalog || checkEpoch != epoch) {
            clearSearches();
            searchCatalog = catalog;
            checkEpoch = epoch;
        }
        var channels = threadConfiguration.scheduler().channels();
        long now = host.gameTime();
        if (channels.isEmpty() || retries.nextTick(channels.size(), now) > now) {
            return;
        }
        int visitBudget = Math.min(MachineConfig.FACTORY_THREADS_PER_TICK.get(), channels.size());
        long deadline = RecipeSearch.tickDeadline(System.nanoTime());
        threadConfiguration.visitWindow(visitBudget, visited -> {
            advanceThread(visited.threadId(), catalog, now, metrics, serverTick, deadline);
            return searchCatalog == catalog && System.nanoTime() - deadline < 0;
        });
    }

    private void advanceThread(String threadId, RecipeCatalog catalog, long now, ControllerMetrics metrics, long serverTick, long deadline) {
        var thread = threadConfiguration.scheduler().channel(threadId);
        if (thread == null) {
            releaseCatalog(threadId);
            return;
        }
        if (retries.waiting(threadId, now)) {
            return;
        }
        if (!thread.enabled() || thread.state() == FactoryThreadState.State.INVALID || host.hasRuns(threadId)) {
            releaseCatalog(threadId);
            retries.park(threadId);
            return;
        }
        if (!host.startAllowed(thread.threadId())) {
            releaseCatalog(threadId);
            retries.park(threadId);
            threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.THREAD_LIMIT);
            return;
        }
        var attempt = searches.get(thread.threadId());
        var search = attempt == null ? null : attempt.search();
        long visitRevision = wakeRevision;
        long started = System.nanoTime();
        boolean inputMissChanged = search != null && search.buildingInputMiss() && attempt.inputRevision() != inputRevision;
        if (search != null && (inputMissChanged || !search.dependenciesCurrent())) {
            // Keep the enclosing recipe cursor when only the selected unpaid plan's
            // resource witness changed. The search will rebind that candidate on
            // its next visit; context/identity invalidation still clears the thread.
            if (!inputMissChanged && search.retrySelectedResources()) {
                retries.reset(thread.threadId());
                threadConfiguration.updateThreadState(
                        thread.threadId(),
                        FactoryThreadState.State.WAITING,
                        FactoryThreadState.Reason.STALE_RESOURCES);
                metrics.recordSearch(System.nanoTime() - started, serverTick);
                return;
            }
            recordSearchInvalidation(thread.threadId(), search);
            var interrupted = search.interruptedIndex();
            discardThread(threadId);
            if (interrupted != null) {
                indexContinuations.put(threadId, interrupted);
            }
            search = null;
        }
        if (search == null) {
            var allowed = thread.lockedRecipe() == null ? null : Set.of(thread.lockedRecipe().toString());
            long capturedInputRevision = inputRevision;
            openingThread = threadId;
            try {
                var miss = missingInputs.get(threadId);
                if (miss != null) {
                    var status = miss.advance(catalog, now, MachineConfig.FACTORY_SEARCH_WORK.get(), deadline);
                    // Relevant changes remove this proof, including changes during the
                    // scan. Unrelated energy traffic must not cancel a completed check.
                    if (missingInputs.get(threadId) == miss) {
                        if (status == RecipeInputMiss.Status.STALE) {
                            missingInputs.remove(threadId);
                            retries.reset(threadId);
                        } else if (status == RecipeInputMiss.Status.UNCHANGED) {
                            retries.deferVerified(threadId, miss.nextCheck());
                        }
                    }
                    // A stale or reentrantly invalidated proof starts a fresh search on the next
                    // visit.
                    metrics.recordSearch(System.nanoTime() - started, serverTick);
                    return;
                }
                var request = catalogRequests.computeIfAbsent(threadId, ignored -> new RecipeCatalogRequest());
                search = host.beginSearch(
                        thread.threadId(),
                        catalog,
                        allowed,
                        lockedRestarts.remove(thread.threadId()),
                        indexContinuations.remove(thread.threadId()),
                        request);
                if (openingThread != null && request.preparing()) {
                    retries.reset(threadId);
                    metrics.recordSearch(System.nanoTime() - started, serverTick);
                    threadConfiguration
                            .updateThreadState(threadId, FactoryThreadState.State.WAITING, FactoryThreadState.Reason.SEARCH_BUDGET);
                    return;
                }
                request.close();
                catalogRequests.remove(threadId, request);
                if (openingThread == null) {
                    // An external invalidation arrived before the attempt could be indexed.
                    if (search != null) {
                        search.close();
                    }
                    metrics.recordSearch(System.nanoTime() - started, serverTick);
                    return;
                }
            } catch (RuntimeException failure) {
                releaseCatalog(threadId);
                missingInputs.remove(threadId);
                metrics.recordSearch(System.nanoTime() - started, serverTick);
                if (!(failure instanceof UpgradeRecipeCheckHandlers.FailedException)) {
                    throw failure;
                }
                if (openingThread == null) {
                    return;
                }
                allocationFailureDiagnostics.remove(threadId);
                threadConfiguration.updateThreadState(
                        thread.threadId(),
                        FactoryThreadState.State.WAITING,
                        FactoryThreadState.Reason.CHECK_ERROR);
                backoffSearch(threadId, now, visitRevision);
                recordSearchAttempt(thread.threadId());
                return;
            } finally {
                openingThread = null;
            }
            if (search == null) {
                metrics.recordSearch(System.nanoTime() - started, serverTick);
                var reason = thread.upgradeSnapshot().recipeModifiers()
                        .isEmpty() ? FactoryThreadState.Reason.STALE_RESOURCES : FactoryThreadState.Reason.SEARCH_BUDGET;
                threadConfiguration.updateThreadState(thread.threadId(), FactoryThreadState.State.WAITING, reason);
                backoffSearch(threadId, now, visitRevision);
                recordSearchAttempt(thread.threadId());
                return;
            }
            attempt = new Attempt(search, capturedInputRevision, visitRevision);
            searches.put(thread.threadId(), attempt);
        }
        try {
            var activeAttempt = attempt;
            int budget = MachineConfig.FACTORY_SEARCH_WORK.get();
            RecipeSearch.Result result;
            try {
                result = search.advance(budget, deadline);
            } finally {
                metrics.recordSearch(System.nanoTime() - started, serverTick);
            }
            if (searches.get(threadId) != activeAttempt) {
                return;
            }
            switch (result.status()) {
                case SELECTED -> {
                    result.plan().ifPresent(plan -> {
                        startSelected(thread, activeAttempt, plan, now, budget - result.workUsed());
                    });
                }
                case BUDGET_EXHAUSTED -> threadConfiguration.updateThreadState(
                        thread.threadId(),
                        FactoryThreadState.State.WAITING,
                        search
                                .allocationInconclusive() ? FactoryThreadState.Reason.CHECK_ERROR : FactoryThreadState.Reason.SEARCH_BUDGET);
                case NO_MATCH -> {
                    var inputMiss = search.missingInputs();
                    if (inputMiss != null && activeAttempt.inputRevision() != inputRevision) {
                        discardThread(threadId);
                        return;
                    }
                    var missing = search.missingResource();
                    var continuation = search.indexContinuation();
                    if (continuation == null) {
                        indexContinuations.remove(threadId);
                    } else {
                        indexContinuations.put(threadId, continuation);
                    }
                    FactoryThreadState.Reason reason;
                    if (missing.isPresent()) {
                        reason = RecipeResourceRequirements.factoryReason(missing.orElseThrow());
                    } else if (thread.lockedRecipe() == null) {
                        reason = FactoryThreadState.Reason.NO_RECIPE;
                    } else {
                        reason = FactoryThreadState.Reason.INPUT_MISSING;
                    }
                    threadConfiguration.updateThreadState(thread.threadId(), FactoryThreadState.State.WAITING, reason);
                    if (searches.get(threadId) != activeAttempt) {
                        return;
                    }
                    clearThread(thread.threadId());
                    allocationFailureDiagnostics.remove(threadId);
                    if (search.resourcesChangedAtCompletion() || inputMiss != null && activeAttempt.inputRevision() != inputRevision) {
                        retries.reset(threadId);
                    } else if (inputMiss != null) {
                        missingInputs.put(threadId, inputMiss);
                        retries.deferInputCheck(threadId, now);
                    } else {
                        backoffSearch(threadId, now, activeAttempt.wakeRevision());
                    }
                }
                default -> {}
            }
        } catch (RuntimeException failure) {
            if (searches.get(threadId) != attempt) {
                return;
            }
            if ((failure instanceof UpgradeRecipeCheckHandlers.StaleException || failure instanceof RecipeSearchInvalidation) && search.retrySelectedResources()) {
                retries.reset(threadId);
                threadConfiguration
                        .updateThreadState(threadId, FactoryThreadState.State.WAITING, FactoryThreadState.Reason.SEARCH_BUDGET);
                return;
            }
            boolean stale = failure instanceof UpgradeRecipeCheckHandlers.StaleException || failure instanceof RecipeSearchInvalidation;
            if (stale) {
                var interrupted = search.interruptedIndex();
                if (interrupted != null) {
                    indexContinuations.put(threadId, interrupted);
                }
            }
            boolean retained = failure instanceof RecipeItemPayments.InconclusiveAllocationException inconclusive && search.retainAllocationFailure(inconclusive);
            if (!retained) {
                clearThread(thread.threadId());
            } else if (attempt.wakeRevision() != wakeRevision) {
                // The next bounded recheck consumes this wake on the same proof.
                searches.put(threadId, new Attempt(search, attempt.inputRevision(), wakeRevision));
            }
            if (stale && indexContinuations.containsKey(threadId)) {
                retries.reset(threadId);
            } else {
                backoffSearch(threadId, now, attempt.wakeRevision());
            }
            if (!retained && failure instanceof RecipeItemPayments.InconclusiveAllocationException inconclusive) {
                recordAllocationFailure(threadId, inconclusive);
            } else {
                allocationFailureDiagnostics.remove(threadId);
                if (retained && !failure.toString().equals(searchInvalidations.put(threadId, failure.toString()))) {
                    ModularMachine.LOGGER
                            .warn("Factory recipe allocation is inconclusive in thread {}: {}", threadId, failure.getMessage());
                }
            }
            if (failure instanceof RecipeSearchInvalidation) {
                ModularMachine.LOGGER
                        .debug("Factory recipe search lost its first proof in thread {}: {}", threadId, failure.getMessage());
            }
            var reason = stale ? FactoryThreadState.Reason.STALE_RESOURCES : FactoryThreadState.Reason.CHECK_ERROR;
            threadConfiguration.updateThreadState(thread.threadId(), FactoryThreadState.State.WAITING, reason);
        }
        recordSearchAttempt(thread.threadId());
    }

    private void startSelected(FactoryThreadState thread, Attempt attempt, RecipeStartPlan plan, long now, int workBudget) {
        var activeSearch = attempt.search();
        var nativeRecipe = host.definitionForStart(plan);
        if (searches.get(thread.threadId()) != attempt) {
            return;
        }
        if (nativeRecipe == null) {
            clearThread(thread.threadId());
            allocationFailureDiagnostics.remove(thread.threadId());
            backoffSearch(thread.threadId(), now, attempt.wakeRevision());
            return;
        }
        int threadLimit = host.parallelLimit(thread.threadId());
        int upgradeLimit = host.maximumUpgradeRuns();
        // A single resource check distinguishes missing upgrade costs from missing
        // inputs.
        int probeLimit = Math
                .min(nativeRecipe.parallelized() ? threadLimit : Math.min(threadLimit, 1), Math.max(1, upgradeLimit));
        var outputs = plan.prepareOutputLimit(workBudget);
        workBudget -= outputs.workUsed();
        if (!outputs.complete()) {
            threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.SEARCH_BUDGET);
            return;
        }
        var inputs = plan.prepareInputLimit(Math.min(probeLimit, outputs.maximum()), workBudget);
        workBudget -= inputs.workUsed();
        if (!inputs.complete()) {
            threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.SEARCH_BUDGET);
            return;
        }
        int resourceLimit = inputs.maximum();
        int upper = Math.min(resourceLimit, upgradeLimit);
        int maxInstances = upper == 0 ? 0 : plan.prepareParallel(nativeRecipe, upper, workBudget);
        if (maxInstances < 0) {
            threadConfiguration.updateThreadState(
                    thread.threadId(),
                    FactoryThreadState.State.WAITING,
                    FactoryThreadState.Reason.SEARCH_BUDGET);
            return;
        }
        var startResult = FactoryRecipeStarter.Result.STALE;
        if (maxInstances == 0 && plan.modifiedOutputsRejected()) {
            startResult = FactoryRecipeStarter.Result.CHECK_REJECTED;
        } else if (maxInstances == 0 && resourceLimit > 0) {
            startResult = FactoryRecipeStarter.Result.UPGRADE_COST_MISSING;
        }
        if (maxInstances > 1) {
            var parallelResult = host.startParallel(thread.threadId(), plan, maxInstances, plan.parallelBudgetRemaining());
            startResult = switch (parallelResult) {
                case STARTED -> FactoryRecipeStarter.Result.STARTED;
                case CHECK_REJECTED -> FactoryRecipeStarter.Result.CHECK_REJECTED;
                case CHECK_PENDING -> FactoryRecipeStarter.Result.CHECK_PENDING;
                case CHECK_ERROR -> FactoryRecipeStarter.Result.CHECK_ERROR;
                case UPGRADE_COST_MISSING -> FactoryRecipeStarter.Result.UPGRADE_COST_MISSING;
                default -> FactoryRecipeStarter.Result.STALE;
            };
        } else if (maxInstances == 1) {
            startResult = host.startSingle(thread.threadId(), plan, plan.parallelBudgetRemaining());
        }
        if (startResult == FactoryRecipeStarter.Result.STARTED) {
            // A committed plan, including its random draws and admissions, is single-use.
            if (searches.remove(thread.threadId(), attempt)) {
                if (thread.lockedRecipe() != null) {
                    var restart = activeSearch.lockedRestart(thread.lockedRecipe().toString(), threadConfiguration.revision());
                    if (restart != null) {
                        lockedRestarts.put(thread.threadId(), restart);
                    }
                } else {
                    var continuation = activeSearch.afterStart();
                    if (continuation != null) {
                        indexContinuations.put(thread.threadId(), continuation);
                    }
                }
                activeSearch.close();
                retries.park(thread.threadId());
            }
            threadConfiguration
                    .updateThreadState(thread.threadId(), FactoryThreadState.State.RUNNING, FactoryThreadState.Reason.NONE);
            allocationFailureDiagnostics.remove(thread.threadId());
        } else {
            if (searches.get(thread.threadId()) != attempt) {
                return;
            }
            if (startResult != FactoryRecipeStarter.Result.CHECK_PENDING) {
                allocationFailureDiagnostics.remove(thread.threadId());
            }
            if (startResult == FactoryRecipeStarter.Result.STALE) {
                ModularMachine.LOGGER.debug(
                        "Factory recipe start lost its first proof in thread {}: {}",
                        thread.threadId(),
                        plan.sourceInvalidation().orElse(null));
            }
            var reason = switch (startResult) {
                case CHECK_REJECTED -> FactoryThreadState.Reason.NO_RECIPE;
                case CHECK_PENDING -> FactoryThreadState.Reason.SEARCH_BUDGET;
                case CHECK_ERROR -> FactoryThreadState.Reason.CHECK_ERROR;
                case UPGRADE_COST_MISSING -> FactoryThreadState.Reason.UPGRADE_COST_MISSING;
                default -> FactoryThreadState.Reason.STALE_RESOURCES;
            };
            threadConfiguration.updateThreadState(thread.threadId(), FactoryThreadState.State.WAITING, reason);
            if (startResult == FactoryRecipeStarter.Result.CHECK_REJECTED && activeSearch.rejectSelected(plan)) {
                retries.reset(thread.threadId());
                return;
            }
            if (startResult == FactoryRecipeStarter.Result.STALE && activeSearch.retrySelectedResources(plan)) {
                retries.reset(thread.threadId());
                return;
            }
            if (startResult == FactoryRecipeStarter.Result.STALE && plan.selectionSuperseded()) {
                var continuation = activeSearch.indexContinuation();
                if (continuation != null) {
                    indexContinuations.put(thread.threadId(), continuation);
                }
                clearThread(thread.threadId());
                retries.reset(thread.threadId());
                return;
            }
            if (startResult != FactoryRecipeStarter.Result.CHECK_PENDING) {
                clearThread(thread.threadId());
                backoffSearch(thread.threadId(), now, attempt.wakeRevision());
            }
        }
    }

    private void recordSearchAttempt(String threadId) {
        threadConfiguration.recordAttempt(threadId, host.hasRuns(threadId));
    }

    public void invalidate() {
        clearSearches();
        suspended = false;
        signalChange();
    }

    private void clearSearches() {
        openingThread = null;
        searches.values().forEach(attempt -> attempt.search().close());
        searches.clear();
        catalogRequests.values().forEach(RecipeCatalogRequest::close);
        catalogRequests.clear();
        lockedRestarts.clear();
        indexContinuations.clear();
        missingInputs.clear();
        retries.clear();
        searchInvalidations.clear();
        allocationFailureDiagnostics.clear();
        searchCatalog = null;
    }

    public void invalidateThread(String threadId, long now) {
        discardThread(threadId);
        suspended = false;
        signalChange();
    }

    private void discardThread(String threadId) {
        if (threadId.equals(openingThread)) {
            openingThread = null;
        }
        clearThread(threadId);
        allocationFailureDiagnostics.remove(threadId);
        lockedRestarts.remove(threadId);
        indexContinuations.remove(threadId);
        retries.reset(threadId);
    }

    private void releaseCatalog(String threadId) {
        var request = catalogRequests.remove(threadId);
        if (request != null) {
            request.close();
        }
    }

    private void clearThread(String threadId) {
        releaseCatalog(threadId);
        var removed = searches.remove(threadId);
        if (removed != null) {
            removed.search().close();
        }
        missingInputs.remove(threadId);
        searchInvalidations.remove(threadId);
    }

    private void recordSearchInvalidation(String threadId, RecipeSearch search) {
        try {
            var invalidation = search.invalidation();
            var text = invalidation.toString();
            if (!text.equals(searchInvalidations.put(threadId, text))) {
                ModularMachine.LOGGER
                        .debug("Factory recipe search lost its first proof in thread {}: {}", threadId, invalidation.getMessage());
            }
        } catch (RuntimeException diagnosticFailure) {
            ModularMachine.LOGGER.debug(
                    "Factory recipe search proof was invalidated in thread {} before its cause could be read",
                    threadId,
                    diagnosticFailure);
        }
    }

    private void backoffSearch(String threadId, long now, long observedRevision) {
        // A notification may have arrived on an earlier slice of this search.
        // Finish the bounded pass, but never let its negative result hide the wake.
        if (observedRevision == wakeRevision) {
            retries.defer(threadId, now);
        } else {
            retries.reset(threadId);
        }
    }

    /**
     * Resource changes wake idle retries without discarding an in-flight search.
     */
    public void wakeRetries() {
        if (suspended) {
            return;
        }
        missingInputs.clear();
        inputRevision++;
        wakeRevision++;
        retries.wake();
        allocationFailureDiagnostics.clear();
        signalChange();
    }

    public void wakeScriptChecks() {
        if (searchCatalog != null && searchCatalog.requiresScriptData(null)) {
            wakeRetries();
        }
    }

    public void wakeRetries(ResourcePortHost port) {
        if (!RecipeSearch.wakesOnPortChange(searchCatalog, port.resources().kind())) {
            return;
        }
        if (port.resources().configuration().canGroupInput()) {
            inputRevision++;
            missingInputs.entrySet().removeIf(entry -> {
                if (!entry.getValue().portChanged(port)) {
                    return false;
                }
                retries.cancelInputCheck(entry.getKey());
                return true;
            });
        }
        wakeRevision++;
        retries.wakeResources();
        allocationFailureDiagnostics.clear();
        if (!suspended && retries.hasReady(threadConfiguration.scheduler().channels().size())) {
            signalChange();
        }
    }

    private void recordAllocationFailure(String threadId, RecipeItemPayments.InconclusiveAllocationException failure) {
        var diagnostics = allocationFailureDiagnostics
                .computeIfAbsent(threadId, ignored -> new RepeatedAllocationFailureDiagnostics());
        var update = diagnostics.record(failure);
        if (update.attempts() == 1) {
            ModularMachine.LOGGER.warn(
                    "Factory recipe item allocation is inconclusive in thread {} (attempt {}): {}",
                    threadId,
                    update.attempts(),
                    failure.getMessage());
        } else if (update.logRepeatedFailure()) {
            ModularMachine.LOGGER.warn(
                    "Factory recipe item allocation remains inconclusive in thread {} after {} attempts: {}",
                    threadId,
                    update.attempts(),
                    failure.getMessage());
        }
    }

    /**
     * One wait per channel. An absent wait means unvisited or still working.
     * Separate time indexes let resource notifications clear ordinary backoff
     * without walking input proofs or threads parked on admission.
     */
    static final class Retries {

        private record Retry(String threadId, long after, int interval) {}

        private static final class Deadlines {

            private final Map<String, Retry> byThread = new HashMap<>();
            private final TreeSet<Retry> ordered = new TreeSet<>(
                    Comparator.comparingLong(Retry::after).thenComparing(Retry::threadId));

            long earliest() {
                return ordered.isEmpty() ? Long.MAX_VALUE : ordered.first().after();
            }

            void add(Retry retry) {
                byThread.put(retry.threadId(), retry);
                ordered.add(retry);
            }

            void remove(String threadId) {
                var removed = byThread.remove(threadId);
                if (removed != null) {
                    ordered.remove(removed);
                }
            }

            void clear() {
                byThread.clear();
                ordered.clear();
            }
        }

        private final Deadlines backoffs = new Deadlines();
        private final Deadlines inputChecks = new Deadlines();
        private final Set<String> parked = new HashSet<>();

        boolean hasReady(int channelCount) {
            return backoffs.byThread.size() + inputChecks.byThread.size() + parked.size() < channelCount;
        }

        long nextTick(int channelCount, long now) {
            if (channelCount == 0) {
                return Long.MAX_VALUE;
            }
            return hasReady(channelCount) ? now : Math.min(backoffs.earliest(), inputChecks.earliest());
        }

        private Retry retry(String threadId) {
            var retry = backoffs.byThread.get(threadId);
            return retry == null ? inputChecks.byThread.get(threadId) : retry;
        }

        boolean waiting(String threadId, long now) {
            var retry = retry(threadId);
            return retry == null ? parked.contains(threadId) : now < retry.after();
        }

        void defer(String threadId, long now) {
            defer(backoffs, threadId, now);
        }

        void deferInputCheck(String threadId, long now) {
            defer(inputChecks, threadId, now);
        }

        private void defer(Deadlines deadlines, String threadId, long now) {
            var previous = retry(threadId);
            int delay = previous == null ? SEARCH_RETRY_INITIAL : Math.min(SEARCH_RETRY_MAX, previous.interval() * 2);
            reset(threadId);
            deadlines.add(new Retry(threadId, now + delay, delay));
        }

        void reset(String threadId) {
            backoffs.remove(threadId);
            inputChecks.remove(threadId);
            parked.remove(threadId);
        }

        void park(String threadId) {
            reset(threadId);
            parked.add(threadId);
        }

        void unpark() {
            parked.clear();
        }

        void deferVerified(String threadId, long after) {
            reset(threadId);
            inputChecks.add(new Retry(threadId, after, SEARCH_RETRY_MAX));
        }

        void cancelInputCheck(String threadId) {
            inputChecks.remove(threadId);
        }

        void wakeResources() {
            backoffs.clear();
        }

        void wake() {
            wakeResources();
            inputChecks.clear();
        }

        void clear() {
            wake();
            unpark();
        }
    }
}
