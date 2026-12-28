package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchInputGroup;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.controller.ProductionGate;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState.Stamp;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.parallel.ParallelCapacity.Snapshot;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket.Fence;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket.Invalidation;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceCapture.CaptureMode;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.structure.StructureRoles;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;

import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.Set;

/**
 * Original structure/script/upgrade/parallel proofs shared by grouped ticket
 * views.
 */
final class RecipeTicketProof {

    interface HatchImageFence {

        int expectedHatchCount();

        boolean matches(int index, RecipeHatchSnapshot hatch);

        void beginValidation();

        void reject();
    }

    final RecipePlanningHost planning;
    final RecipePlanningHost.Ordinary ordinary;
    final RecipePlanningHost.Factory factory;
    final StructureService.StructureSubject owner;
    final ServerLevel level;
    final StructureService.Registration registration;
    final StructureRoles roles;
    final long structureRevision;
    final FactoryConfiguration configuration;
    final Stamp scriptStamp;
    final long capturedTick;
    final List<RecipeHatchSnapshot> hatches;
    final List<GroupStamp> groups;
    final CaptureMode mode;
    final PatternSearchSources patternSources;
    final Snapshot parallel;
    final UpgradeSnapshot ordinaryUpgrades;

    RecipeTicketProof(StructureService.StructureSubject owner, ServerLevel level, StructureService.Registration registration, List<RecipeHatchSnapshot> hatches, CaptureMode mode, List<GroupStamp> groups, PatternSearchSources patternSources, boolean includeScriptData, FactoryConfiguration configuration) {
        this.owner = owner;
        planning = owner instanceof RecipePlanningHost host ? host : null;
        ordinary = owner instanceof RecipePlanningHost.Ordinary host ? host : null;
        factory = owner instanceof RecipePlanningHost.Factory host ? host : null;
        this.level = level;
        this.registration = registration;
        roles = registration.roles();
        structureRevision = registration.verifier.revision();
        this.configuration = configuration;
        scriptStamp = mode == CaptureMode.ALL ? MachineControllerScriptDataService
                .stamp(owner, includeScriptData || hasUpgradeCallbacks(owner)) : null;
        capturedTick = level.getGameTime();
        this.hatches = List.copyOf(hatches);
        this.mode = mode;
        this.groups = List.copyOf(groups);
        ordinaryUpgrades = mode == CaptureMode.ALL && ordinary != null ? ordinary.upgradeSnapshot() : null;
        parallel = mode == CaptureMode.ALL ? ParallelCapacity.capture(registration, level) : null;
        this.patternSources = patternSources;
    }

    static boolean productionCurrent(StructureService.StructureSubject owner, ServerLevel level, StructureService.Registration registration) {
        if (registration == null || registration.controller != owner || owner.structureRegistration() != registration || owner.structureLevel() != level) {
            return false;
        }
        return owner instanceof ProductionGate gate ? gate.canCommitProduction() : registration.canCommit(level);
    }

    private static boolean hasUpgradeCallbacks(StructureService.StructureSubject owner) {
        if (owner instanceof UpgradeBusOwner upgraded) {
            for (var bus : upgraded.upgradeCallbackBuses()) {
                if (bus.recipeCheckRequired(upgraded) || bus.startDataRequired(upgraded) || bus.startBusDataRequired(upgraded)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Shared by grouped views and physical input misses. A null thread keeps the unbound factory scope. */
    record FactoryConfiguration(String threadId, long revision) {

        boolean current(RecipePlanningHost.Factory factory) {
            return factory.threadConfigurationRevision(threadId) == revision;
        }
    }

    boolean configurationCurrent() {
        return configuration == null || configuration.current(factory);
    }

    private Invalidation planningInvalidation() {
        if (ordinaryUpgrades != null && !ordinary.upgradeSnapshotCurrent(ordinaryUpgrades) || mode == CaptureMode.ALL && factory != null && !factory.upgradeRestrictionsCurrent()) {
            return invalid(Fence.UPGRADES);
        }
        if (!configurationCurrent()) {
            return new Invalidation(Fence.THREAD_CONFIGURATION, "", configuration.revision(), factory.threadConfigurationRevision(configuration.threadId()));
        }
        return parallel != null && !parallel.current() ? invalid(Fence.PARALLEL) : null;
    }

    boolean includesScriptData() {
        return scriptStamp == null || scriptStamp.includesData();
    }

    Invalidation scriptInvalidation() {
        if (scriptStamp == null) {
            return null;
        }
        var actual = MachineControllerScriptDataService.stamp(owner, scriptStamp.includesData());
        if (actual == scriptStamp) {
            return null;
        }
        return new Invalidation(Fence.SCRIPT, "", scriptStamp.revision(), actual == null ? -1 : actual.revision());
    }

    RecipeTicketProof(RecipeTicketProof source, List<RecipeHatchSnapshot> hatches, long tick) {
        this(source, hatches, tick, null);
    }

    RecipeTicketProof(RecipeTicketProof source, List<RecipeHatchSnapshot> hatches, long tick, HatchKind groupKind) {
        this(source, hatches, tick, groupKind, source.patternSources);
    }

    RecipeTicketProof(RecipeTicketProof source, List<RecipeHatchSnapshot> hatches, long tick, HatchKind groupKind, PatternSearchSources sources) {
        owner = source.owner;
        planning = source.planning;
        ordinary = source.ordinary;
        factory = source.factory;
        level = source.level;
        registration = source.registration;
        roles = source.roles;
        structureRevision = source.structureRevision;
        configuration = source.configuration;
        scriptStamp = source.scriptStamp;
        capturedTick = tick;
        this.hatches = hatches;
        mode = source.mode;
        groups = groupKind == null ? source.groups : source.groups.stream()
                .filter(group -> group.resources().kind() == groupKind).toList();
        parallel = source.parallel;
        ordinaryUpgrades = source.ordinaryUpgrades;
        patternSources = sources;
    }

    record GroupStamp(String part, ResourceHatchHost host, HatchChannel channel, ResourceHatchComponent resources, int group, long revision) {

        GroupStamp(String part, HatchChannel channel) {
            this(part, channel.host(), channel, channel.resources(), HatchInputGroup.numberFor(channel), HatchInputGroup.revisionFor(channel));
        }

        boolean current(ServerLevel level) {
            return HatchResourceAccess.current(level, host.getBlockPos(), host, channel, resources) && HatchInputGroup.revisionFor(channel) == revision && HatchInputGroup.numberFor(channel) == group;
        }
    }

    boolean matchesDependencies(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents, boolean compareContents) {
        return matchesDependencies(patternSource, contents, compareContents, false);
    }

    boolean matchesDependencies(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents, boolean compareContents, boolean preparation) {
        return matchesDependencies(patternSource, contents, compareContents, preparation, null);
    }

    boolean matchesDependencies(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents, boolean compareContents, boolean preparation, HatchImageFence hatchImageFence) {
        return firstInvalidation(patternSource, contents, compareContents, preparation, hatchImageFence) == null;
    }

    Invalidation firstInvalidation(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents, boolean compareContents, boolean preparation) {
        return firstInvalidation(patternSource, contents, compareContents, preparation, null);
    }

    Invalidation firstInvalidation(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents, boolean compareContents, boolean preparation, HatchImageFence hatchImageFence) {
        return firstInvalidation(patternSource, contents, compareContents, preparation, hatchImageFence, null);
    }

    Invalidation firstInvalidation(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents, boolean compareContents, boolean preparation, HatchImageFence hatchImageFence, Set<ItemResourceKey> preparationOutputKeys) {
        return firstInvalidation(
                patternSource,
                contents,
                compareContents,
                preparation ? Validation.PREPARATION : Validation.EXACT,
                hatchImageFence,
                preparationOutputKeys);
    }

    boolean builtinSearchMissCurrent(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents) {
        return firstInvalidation(patternSource, contents, true, Validation.SEARCH_MISS, null, null) == null;
    }

    /**
     * Context fences for detached planning; deliberately grants no content
     * authority.
     */
    Invalidation preparationContextInvalidation(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents) {
        return firstInvalidation(patternSource, contents, false, Validation.CONTEXT, null, null);
    }

    private enum Validation {

        EXACT,
        PREPARATION,
        CONTEXT,
        SEARCH_MISS;

        boolean usesPreparationStamp(RecipeHatchSnapshot hatch) {
            return this == PREPARATION || this == SEARCH_MISS && hatch.kind().resource() == ResourceType.ENERGY;
        }
    }

    private Invalidation firstInvalidation(PatternInputSource patternSource, List<RecipeHatchSnapshot> contents, boolean compareContents, Validation validation, HatchImageFence hatchImageFence, Set<ItemResourceKey> preparationOutputKeys) {
        boolean contextOnly = validation == Validation.CONTEXT;
        if (patternSource != null && !(contextOnly ? patternSource.contextCurrent() : patternSource.current())) {
            return invalid(Fence.PATTERN_SOURCE);
        }
        var scriptFailure = scriptInvalidation();
        if (scriptFailure != null) {
            return scriptFailure;
        }
        var planningFailure = planningInvalidation();
        if (planningFailure != null) {
            return planningFailure;
        }
        if (registration.roles() != roles) {
            return invalid(Fence.STRUCTURE);
        }
        if (ordinary != null) {
            if (ordinary.structureRegistration() != registration || registration.verifier.revision() != structureRevision || !ordinary.canCommitProduction()) {
                return new Invalidation(Fence.STRUCTURE, "", structureRevision, registration.verifier.revision());
            }
        } else if (owner.structureLevel() != level || owner.structureRegistration() != registration || registration.verifier.revision() != structureRevision || !owner.revalidateStructure(registration)) {
            return new Invalidation(Fence.STRUCTURE, "", structureRevision, registration.verifier.revision());
        }
        if (hatchImageFence != null && contents.size() != hatchImageFence.expectedHatchCount()) {
            hatchImageFence.reject();
            return new Invalidation(Fence.HATCH_STAMP, "", hatchImageFence.expectedHatchCount(), contents.size());
        }
        long[] itemRevisions = validation == Validation.PREPARATION ? new long[contents.size()] : null;
        if (itemRevisions != null) {
            for (int index = 0; index < contents.size(); index++) {
                var hatch = contents.get(index);
                itemRevisions[index] = projectedItem(hatch, preparationOutputKeys) ? hatch.resources()
                        .resourceRevision() : -1;
            }
        }
        if (compareContents) {
            for (int index = 0; index < contents.size(); index++) {
                var hatch = contents.get(index);
                boolean projected = validation.usesPreparationStamp(hatch);
                boolean current = projected ? hatch.matchesPreparation(level, preparationOutputKeys) : hatch.matches(level);
                if (!current) {
                    return hatchInvalid(Fence.HATCH_CONTENTS, hatch);
                }
                if (hatchImageFence != null && !hatchImageFence.matches(index, hatch)) {
                    hatchImageFence.reject();
                    return hatchInvalid(Fence.HATCH_STAMP, hatch);
                }
            }
        }
        // A component comparator may reenter. Recheck plain identity/version fences
        // after all content
        // reads.
        for (var hatch : contents) {
            boolean current;
            if (contextOnly) {
                current = hatch.preparationContextStampCurrent(level);
            } else if (validation.usesPreparationStamp(hatch)) {
                current = hatch.samePreparationStamp(level, preparationOutputKeys);
            } else {
                current = hatch.sameLiveStamp(level);
            }
            if (!current || !hatch.patternInput() && hatch.resources().resourceTransactionInProgress()) {
                return hatchInvalid(Fence.HATCH_STAMP, hatch);
            }
        }
        if (registration.roles() != roles || registration.verifier.revision() != structureRevision || !productionCurrent(owner, level, registration)) {
            return new Invalidation(Fence.STRUCTURE, "", structureRevision, registration.verifier.revision());
        }

        for (var group : groups) {
            if (!group.current(level)) {
                return new Invalidation(
                        Fence.INPUT_GROUP,
                        group.part(),
                        group.revision(),
                        HatchInputGroup.revisionFor(group.channel()));
            }
        }
        scriptFailure = scriptInvalidation();
        if (scriptFailure != null) {
            return scriptFailure;
        }
        planningFailure = planningInvalidation();
        if (planningFailure != null) {
            return planningFailure;
        }
        if (contextOnly) {
            if (patternSource != null && !patternSource.contextStampCurrent()) {
                return invalid(Fence.PATTERN_SOURCE);
            }
            // Owner predicates may reenter or replace a hatch. Recheck the plain
            // address context after them without invoking item component comparators.
            for (var hatch : contents) {
                if (!hatch.preparationContextStampCurrent(level)) {
                    return hatchInvalid(Fence.HATCH_STAMP, hatch);
                }
            }
        }
        // The owner predicates above can also compare components or reenter. This
        // final item stamp deliberately invokes no component comparator.
        if (itemRevisions != null) {
            for (int index = 0; index < contents.size(); index++) {
                var hatch = contents.get(index);
                if (projectedItem(hatch, preparationOutputKeys) && !hatch.sameItemPreparationStamp(level, itemRevisions[index])) {
                    return hatchInvalid(Fence.HATCH_STAMP, hatch);
                }
            }
        }
        return null;
    }

    private static boolean projectedItem(RecipeHatchSnapshot hatch, Set<ItemResourceKey> outputKeys) {
        return !hatch.patternInput() && (hatch.kind() == HatchKind.ITEM_INPUT || hatch.kind() == HatchKind.ITEM_OUTPUT && outputKeys != null);
    }

    private Invalidation invalid(Fence fence) {
        return new Invalidation(fence, "", -1, -1);
    }

    private static Invalidation hatchInvalid(Fence fence, RecipeHatchSnapshot hatch) {
        long actual = hatch.patternInput() ? -1 : hatch.resources().resourceRevision();
        return new Invalidation(fence, hatch.partId(), hatch.revision(), actual);
    }
}
