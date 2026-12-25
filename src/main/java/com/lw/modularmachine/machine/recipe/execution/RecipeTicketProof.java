package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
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

    final MachineControllerBlockEntity controller;
    final StructureService.StructureSubject owner;
    final ServerLevel level;
    final StructureService.Registration registration;
    final StructureRoles roles;
    final long structureRevision;
    final Stamp scriptStamp;
    final long capturedTick;
    final List<RecipeHatchSnapshot> hatches;
    final List<GroupStamp> groups;
    final CaptureMode mode;
    final PatternSearchSources patternSources;
    final Snapshot parallel;
    final UpgradeSnapshot ordinaryUpgrades;

    RecipeTicketProof(StructureService.StructureSubject owner, ServerLevel level, StructureService.Registration registration, List<RecipeHatchSnapshot> hatches, CaptureMode mode, List<GroupStamp> groups, PatternSearchSources patternSources, boolean includeScriptData) {
        this.owner = owner;
        controller = owner instanceof MachineControllerBlockEntity ordinary ? ordinary : null;
        this.level = level;
        this.registration = registration;
        roles = registration.roles();
        structureRevision = registration.verifier.revision();
        scriptStamp = mode == CaptureMode.ALL ? MachineControllerScriptDataService
                .stamp(owner, includeScriptData || hasUpgradeCallbacks(owner)) : null;
        capturedTick = level.getGameTime();
        this.hatches = List.copyOf(hatches);
        this.mode = mode;
        this.groups = List.copyOf(groups);
        ordinaryUpgrades = mode == CaptureMode.ALL && controller != null ? controller.upgradeSnapshot() : null;
        parallel = mode == CaptureMode.ALL ? ParallelCapacity.capture(registration, level) : null;
        this.patternSources = patternSources;
    }

    static boolean productionCurrent(StructureService.StructureSubject owner, ServerLevel level, StructureService.Registration registration) {
        return registration != null && owner.structureRegistration() == registration && owner.structureLevel() == level && (owner instanceof ControllerServices.Host controller ? controller.canCommitProduction() : registration
                .canCommit(level));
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
        controller = source.controller;
        level = source.level;
        registration = source.registration;
        roles = source.roles;
        structureRevision = source.structureRevision;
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
            this(part, channel.host(), channel, channel.resources(), channel.resources().configuration().inputGroup(), channel.resources().configuration().groupRevision());
        }

        boolean current(ServerLevel level) {
            return HatchResourceAccess.current(level, host.getBlockPos(), host, channel, resources) && resources.configuration().groupRevision() == revision && resources.configuration().inputGroup() == group;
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
        if (ordinaryUpgrades != null && !controller.upgradeSnapshotCurrent(ordinaryUpgrades)) {
            return invalid(Fence.UPGRADES);
        }
        if (mode == CaptureMode.ALL && owner instanceof FactoryControllerBlockEntity factory && !factory.upgradeRestrictionsCurrent()) {
            return invalid(Fence.UPGRADES);
        }
        if (parallel != null && !parallel.current()) {
            return invalid(Fence.PARALLEL);
        }
        if (registration.roles() != roles) {
            return invalid(Fence.STRUCTURE);
        }
        if (owner instanceof MachineControllerBlockEntity ordinary) {
            if (ordinary.registration() != registration || registration.verifier.revision() != structureRevision || !ordinary.canCommitProduction()) {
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
                        group.resources().configuration().groupRevision());
            }
        }
        scriptFailure = scriptInvalidation();
        if (scriptFailure != null) {
            return scriptFailure;
        }
        if (ordinaryUpgrades != null && !controller.upgradeSnapshotCurrent(ordinaryUpgrades) || mode == CaptureMode.ALL && owner instanceof FactoryControllerBlockEntity factory && !factory.upgradeRestrictionsCurrent()) {
            return invalid(Fence.UPGRADES);
        }
        if (parallel != null && !parallel.current()) {
            return invalid(Fence.PARALLEL);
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
