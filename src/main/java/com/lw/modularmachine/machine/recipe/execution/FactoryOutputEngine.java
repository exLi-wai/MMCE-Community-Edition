package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Resumable, atomic output planning for every frozen run in a factory thread.
 */
public final class FactoryOutputEngine {

    public enum Result {
        PLANNING,
        BLOCKED,
        STALE,
        COMMITTED,
        UPGRADE_PENDING,
        WAITING_UPGRADE,
        UPGRADE_ERROR
    }

    private static final class Work {

        final FactoryRunSet set;
        final RecipeOutputClaims<ItemResourceKey> itemTotals = new RecipeOutputClaims<>();
        final RecipeOutputClaims<FluidResourceKey> fluidTotals = new RecipeOutputClaims<>();
        final RecipeResourceExecutionRegistry.OutputClaims extensions = new RecipeResourceExecutionRegistry.OutputClaims();
        RecipeResourceExecutionRegistry.OutputClaims.Capture extensionCapture;
        final Set<RequiredHatch> outputHatches = new HashSet<>();
        int runIndex, itemRow, fluidRow, chemicalRow;
        StructureService.Registration registration;
        long structureRevision;
        int bindingIndex;
        boolean mismatched;
        boolean claimsReady;
        boolean waitingForSpace;
        RecipePlanner.PaidOutputs<ItemResourceKey> itemClaims;
        RecipePlanner.PaidOutputs<FluidResourceKey> fluidClaims;
        RecipeExecutionTicket ticket;
        RecipeExecutionTicket extensionTicket;
        RecipeExecutionTicket placementProof;
        final Set<String> changedParts = new HashSet<>();
        ItemOutputLayout.Capture items;
        FluidOutputLayout.Capture fluids;
        ItemOutputLayout itemLayout;
        ItemOutputLayout.Planning itemPlanner;
        FluidOutputLayout.Planning fluidPlanner;
        RecipeResourceExecutionRegistry.OutputPlanning resourcePlanner;

        Work(FactoryRunSet set) {
            this.set = set;
        }

        void close() {
            var previous = resourcePlanner;
            resourcePlanner = null;
            if (previous != null) {
                previous.close();
            }
        }

        void discard() {
            close();
            if (extensionCapture != null) {
                extensionCapture.close();
                extensionCapture = null;
            }
        }

        int captureClaims(ServerLevel level, StructureService.Registration current, int budget) {
            long revision = current.verifier.revision();
            if (registration != current || structureRevision != revision) {
                registration = current;
                structureRevision = revision;
                bindingIndex = 0;
                mismatched = false;
                close();
                ticket = null;
                changedParts.clear();
            }
            int used = 0;
            while (!mismatched && used < budget && (runIndex < set.runs().size() || bindingIndex < set.runs().size())) {
                // A changed structure invalidates the binding proof, not the frozen claims.
                if (bindingIndex <= runIndex && bindingIndex < set.runs().size()) {
                    used++;
                    mismatched = !set.runs().get(bindingIndex++).matchesBindings(current);
                    continue;
                }
                var run = set.runs().get(runIndex);
                if (itemRow < run.outputRowCount("outputs")) {
                    used++;
                    var claim = run.outputClaim(itemRow++, level.registryAccess());
                    itemTotals.add(claim.key(), claim.count(), claim.ignoreOutputCheck());
                    outputHatches.add(new RequiredHatch(HatchKind.ITEM_OUTPUT, claim.key().selector()));
                } else if (fluidRow < run.outputRowCount("fluid_outputs")) {
                    used++;
                    var requirement = run.fluidOutputRequirement(fluidRow++, level.registryAccess());
                    var fluid = requirement.stack();
                    String selector = requirement.selector(run.selectors().fluidOutput());
                    fluidTotals.add(
                            new FluidResourceKey(fluid, level.registryAccess()).withSelector(selector),
                            (long) fluid.getAmount(),
                            requirement.ignoreOutputCheck());
                    outputHatches.add(new RequiredHatch(HatchKind.FLUID_OUTPUT, selector));
                } else if (!run.chemicalOutputsReady()) {
                    used += run.advanceChemicalOutputs(budget - used);
                } else if (chemicalRow < run.chemicalOutputs().size()) {
                    used++;
                    var row = run.chemicalOutputs().get(chemicalRow++);
                    outputHatches.add(new RequiredHatch(HatchKind.CHEMICAL_OUTPUT, row.selector()));
                } else {
                    if (extensionCapture == null) {
                        extensionCapture = extensions.beginAdd(run, level.registryAccess());
                    }
                    var progress = extensionCapture.advance(budget - used);
                    used += progress.workUsed();
                    if (progress.status() == RecipeResourcePlanning.Status.PENDING) {
                        return used;
                    }
                    extensionCapture.close();
                    extensionCapture = null;
                    runIndex++;
                    itemRow = fluidRow = chemicalRow = 0;
                }
            }
            if (runIndex == set.runs().size() && !claimsReady && used < budget) {
                var itemRows = itemTotals.freeze();
                if (!itemRows.isEmpty()) {
                    itemClaims = new RecipePlanner.PaidOutputs<>(set.runs().getFirst().recipeId() + "/parallel", itemRows);
                }
                var fluidRows = fluidTotals.freeze();
                if (!fluidRows.isEmpty()) {
                    fluidClaims = new RecipePlanner.PaidOutputs<>("fluid_outputs", fluidRows);
                }
                claimsReady = true;
                used++;
            }
            return used;
        }

        void captureSpaces(RecipeExecutionTicket current, ServerLevel level) {
            close();
            ticket = current;
            var available = changedParts.isEmpty() ? current : current
                    .forOutputParts(hatch -> !changedParts.contains(hatch.partId()));
            extensionTicket = extensions.requiresAllOutputHatches() ? current : available
                    .forOutputParts(hatch -> hatch.kind() == HatchKind.CHEMICAL_OUTPUT);
            items = itemClaims == null ? null : new ItemOutputLayout.Capture(available, itemTotals.freeze().keys());
            fluids = fluidClaims == null ? null : new FluidOutputLayout.Capture(available, level.registryAccess());
            itemLayout = null;
            itemPlanner = null;
            fluidPlanner = null;
            resourcePlanner = null;
            placementProof = null;
        }

        int advanceSpaces(int budget) {
            int used = 0;
            if (items != null) {
                used += items.advance(budget);
                if (!items.complete() || used == budget) {
                    return used;
                }
                itemLayout = items.layout();
                itemPlanner = itemLayout.planPaidOutputs(itemClaims);
                items = null;
                used++;
            }
            if (fluids != null) {
                used += fluids.advance(budget - used);
                if (!fluids.complete() || used == budget) {
                    return used;
                }
                fluidPlanner = fluids.layout().planPaidOutputs(fluidClaims);
                fluids = null;
                used++;
            }
            if (resourcePlanner == null && used < budget) {
                resourcePlanner = extensions.plan(extensionTicket);
                used++;
            }
            return used;
        }

        Result retryChanged() {
            changedParts.clear();
            if (!extensions.requiresAllOutputHatches()) {
                for (var hatch : ticket.hatches()) {
                    if (!hatch.matches(ticket.level())) {
                        changedParts.add(hatch.partId());
                    }
                }
            }
            close();
            ticket = null;
            return Result.STALE;
        }

        Result blocked() {
            // An unavailable stable subset cannot prove that the full domain is blocked.
            if (!changedParts.isEmpty()) {
                changedParts.clear();
                close();
                ticket = null;
                return Result.PLANNING;
            }
            waitingForSpace = ticket.dependenciesCurrent();
            close();
            ticket = null;
            return Result.BLOCKED;
        }

        Set<RequiredHatch> discardedOutputHatches() {
            var roles = new HashSet<RequiredHatch>();
            if (itemPlanner != null) {
                itemPlanner.discardedOverflow()
                        .forEach(key -> roles.add(new RequiredHatch(HatchKind.ITEM_OUTPUT, key.selector())));
            }
            if (fluidPlanner != null) {
                fluidPlanner.discardedOverflow()
                        .forEach(key -> roles.add(new RequiredHatch(HatchKind.FLUID_OUTPUT, key.selector())));
            }
            resourcePlanner.addDiscardedOutputHatches(roles);
            return roles;
        }

        RecipeExecutionTicket commitTicket(Set<String> items, Set<String> fluids, Set<RequiredHatch> overflow) {
            if (extensions.requiresAllOutputHatches()) {
                return ticket;
            }
            return ticket.forOutputParts(
                    hatch -> overflow.contains(new RequiredHatch(hatch.kind(), hatch.selector())) || switch (hatch.kind()) {
                        case ITEM_OUTPUT -> items.contains(hatch.partId());
                        case FLUID_OUTPUT -> fluids.contains(hatch.partId());
                        case CHEMICAL_OUTPUT -> !changedParts.contains(hatch.partId());
                        default -> false;
                    });
        }
    }

    private final Map<String, Work> workByThread = new HashMap<>();
    private final Map<String, Attempt> attempts = new HashMap<>();
    private final HashSet<String> activeThreads = new HashSet<>();

    private record Attempt(long tick, Result result) {}

    public Result advance(FactoryControllerBlockEntity factory, String threadId, FactoryRunSet set) {
        if (!(factory.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread() || UpgradeLifecyclePublisher.isDispatchingAny()) {
            throw new IllegalStateException("Factory output planning outside server thread");
        }
        if (UpgradeLifecyclePublisher.isDispatchingAny()) {
            return Result.STALE;
        }
        var previous = attempts.get(threadId);
        if (previous != null && previous.tick() == level.getGameTime()) {
            return previous.result() == Result.COMMITTED ? Result.STALE : previous.result();
        }
        if (!activeThreads.add(threadId)) {
            return Result.STALE;
        }
        try {
            var result = advanceOnce(factory, threadId, set, level);
            attempts.put(threadId, new Attempt(level.getGameTime(), result));

            return result;
        } catch (RuntimeException failure) {
            discardThread(threadId);
            attempts.put(threadId, new Attempt(level.getGameTime(), Result.STALE));
            factory.runCoordinator().warnFailure(threadId, "output planning", factory.getBlockPos(), failure);

            return Result.STALE;
        } finally {
            activeThreads.remove(threadId);
        }
    }

    private Result advanceOnce(FactoryControllerBlockEntity factory, String threadId, FactoryRunSet set, ServerLevel level) {
        if (set == null || factory.runSet(threadId) != set || !set.allPendingOutput()) {
            discardThread(threadId);
            return Result.STALE;
        }
        var registration = factory.registration();
        if (registration == null || !factory.canCommitProduction()) {
            discardThread(threadId);
            return Result.STALE;
        }
        var work = workByThread.get(threadId);
        if (work == null || work.set != set) {
            discardThread(threadId);
            work = new Work(set);
            workByThread.put(threadId, work);
        }

        int budget = MachineConfig.FACTORY_OUTPUT_WORK.get();
        try {
            // A completed miss released only the space plan. Keep frozen claims and
            // the binding cursor, then capture a fresh inventory image on this visit.
            work.waitingForSpace = false;
            budget -= work.captureClaims(level, registration, budget);
            if (work.mismatched) {
                return Result.STALE;
            }
            if (work.bindingIndex < set.runs().size() || !work.claimsReady) {
                return Result.PLANNING;
            }
            if (work.ticket != null && !work.extensionTicket.dependenciesCurrent()) {
                return work.retryChanged();
            }
            if (work.ticket == null) {
                var ticket = RecipeResourceCapture
                        .captureOutputs(factory, work.extensions.requiresAllOutputHatches() ? null : work.outputHatches).orElse(null);
                if (ticket == null) {
                    return Result.STALE;
                }
                work.captureSpaces(ticket, level);
            }
            budget -= work.advanceSpaces(budget);
            if (work.resourcePlanner == null) {
                return Result.PLANNING;
            }
        } catch (RuntimeException failure) {
            discardThread(threadId);
            factory.runCoordinator().warnFailure(threadId, "output preparation", factory.getBlockPos(), failure);
            return Result.BLOCKED;
        }
        if (work.fluidPlanner != null && work.fluidPlanner.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
            var fluidResult = work.fluidPlanner.advance(budget);
            budget -= fluidResult.workUsed();
        }
        if (work.fluidPlanner != null && work.fluidPlanner.status() == RecipePlanner.Status.NO_MATCH) {
            return work.blocked();
        }
        if (work.fluidPlanner != null && work.fluidPlanner.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
            return Result.PLANNING;
        }
        if (work.itemPlanner != null) {
            // Item and chemical planning use the same remaining owner budget.
            var itemResult = work.itemPlanner.advance(budget);
            if (itemResult.status() == RecipePlanner.Status.NO_MATCH) {
                return work.blocked();
            }
            if (itemResult.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                return Result.PLANNING;
            }
            budget -= itemResult.workUsed();
        }
        if (work.resourcePlanner.status() != RecipePlanner.Status.SELECTED) {
            work.resourcePlanner.advance(budget);
        }
        if (work.resourcePlanner.status() == RecipePlanner.Status.NO_MATCH) {
            return work.blocked();
        }
        if (work.resourcePlanner.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
            return Result.PLANNING;
        }

        if (work.placementProof == null) {
            var overflow = work.discardedOutputHatches();
            for (var hatch : work.ticket.hatches()) {
                if (work.changedParts.contains(hatch.partId()) && overflow.contains(new RequiredHatch(hatch.kind(), hatch.selector()))) {
                    // An omitted matching tank or bus might still accept this overflow.
                    work.changedParts.clear();
                    work.close();
                    work.ticket = null;
                    return Result.PLANNING;
                }
            }
            var itemTargets = work.itemPlanner == null ? Set.<String>of() : work.itemPlanner.targetParts();
            var fluidTargets = work.fluidPlanner == null ? Set.<String>of() : work.fluidPlanner.targetParts();
            work.placementProof = work.commitTicket(itemTargets, fluidTargets, overflow);
        }
        if (!work.placementProof.dependenciesCurrent()) {
            return work.retryChanged();
        }
        var runtime = factory.upgradeRuntimeWork().prepare(UpgradeRuntimeData.Phase.FINISHED, threadId, set.runs());
        switch (runtime.status()) {
            case PENDING -> {
                return Result.UPGRADE_PENDING;
            }
            case INSUFFICIENT -> {
                return Result.WAITING_UPGRADE;
            }
            case ERROR, INVALID -> {
                return Result.UPGRADE_ERROR;
            }
            case READY -> {}
        }
        Map<String, ItemOutputLayout.Replacement> replacements = work.itemPlanner == null ? Map.of() : work.itemPlanner
                .prepare(work.placementProof);
        var additions = work.fluidPlanner == null ? Map.<String, FluidOutputLayout.Addition>of() : work.fluidPlanner
                .additions();
        var checked = work.placementProof.currentForCommit();
        if (checked.isEmpty()) {
            return work.retryChanged();
        }
        if (factory.runSet(threadId) != set || !logicalHatchesMatch(factory, set)) {
            discardThread(threadId);
            return Result.STALE;
        }
        var checkedPlacement = checked.orElseThrow();
        var checkedResources = checkedPlacement;
        if (!work.extensions.requiresAllOutputHatches()) {
            // Built-in finish strategies plan only against the selected chemical
            // output view. Keep that view when rebinding their detached plans; the
            // outer placement proof remains responsible for native item/fluid targets.
            var refreshedExtension = work.extensionTicket.currentForCommit();
            if (refreshedExtension.isEmpty()) {
                return work.retryChanged();
            }
            checkedResources = refreshedExtension.orElseThrow();
        }
        var upgradeLeases = new ArrayList<UpgradeBusBlockEntity.StartCostLease>();
        var resourceTransaction = new RecipeResourceTransaction();
        var writes = new RecipeOutputWrites(resourceTransaction, RecipeOutputWrites.Scope.PLANNED_TARGETS);
        resourceTransaction.phase().track(upgradeLeases, UpgradeBusBlockEntity.StartCostLease::resolve);
        var additionalResourcePhase = resourceTransaction.phase();
        var patternPhase = resourceTransaction.phase();
        RecipeResourceExecutionRegistry.Prepared additionalResources = null;
        PatternInputTransaction patternRelease = null;
        boolean committed = false;
        try {
            additionalResources = additionalResourcePhase.enlist(work.resourcePlanner.prepared(checkedResources));
            // Component copies may reenter. Retain ownership before any current check,
            // pattern release capture or acquisition can reject this attempt.
            if (!runtime.current()) {
                return Result.STALE;
            }
            if (!additionalResources.current() || !runtime.versionsCurrent()) {
                discardThread(threadId);
                return Result.STALE;
            }
            try {
                patternRelease = patternPhase.enlist(PatternInputTransaction.release(factory, set.runs()));
            } catch (RuntimeException unavailable) {
                return Result.STALE;
            }
            patternRelease.reserve();
            writes.reserve(checked.orElseThrow(), replacements, additions);
            additionalResources.reserveHatches();
            runtime.acquireInto(upgradeLeases);
            patternRelease.apply();
            additionalResources.writeHatches();
            if (!writes.apply(checked.orElseThrow(), replacements, additions)) {
                return Result.STALE;
            }
            if (!factory.runState().removeRunSetIfSame(threadId, set)) {
                return Result.STALE;
            }
            committed = true;
        } catch (RuntimeException failure) {
            factory.runCoordinator().warnFailure(threadId, "output commit", factory.getBlockPos(), failure);
            discardThread(threadId);
            return Result.STALE;
        } finally {
            resourceTransaction.resolve(committed);
        }
        patternRelease.publish();
        additionalResources.publish();
        discardThread(threadId);
        factory.upgradeRuntimeWork().clear(UpgradeRuntimeData.Phase.FINISHED, threadId);
        UpgradeStartCosts.publish(factory, upgradeLeases);
        factory.setChanged();
        UpgradeLifecyclePublisher.recipeFinished(factory, threadId, set.runs());
        writes.publish();
        return Result.COMMITTED;
    }

    /**
     * A preparation exception or a lost ticket does not prove that space is
     * missing.
     */
    public boolean waitingForSpace(String threadId, FactoryRunSet set) {
        var work = workByThread.get(threadId);
        return work != null && work.set == set && work.waitingForSpace;
    }

    private void discardThread(String threadId) {
        var previous = workByThread.remove(threadId);
        if (previous != null) {
            previous.discard();
        }
    }

    public void clear() {
        workByThread.values().forEach(Work::discard);
        workByThread.clear();
        attempts.clear();
    }

    public void invalidate() {
        workByThread.values().forEach(Work::discard);
        workByThread.clear();
    }

    private static boolean logicalHatchesMatch(FactoryControllerBlockEntity factory, FactoryRunSet set) {
        var registration = factory.registration();
        if (registration == null || !factory.canCommitProduction()) {
            return false;
        }
        return set.runs().stream().allMatch(run -> run.matchesBindings(registration));
    }
}
