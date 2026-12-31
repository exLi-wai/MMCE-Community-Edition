package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState.Stamp;
import com.lw.modularmachine.machine.controller.script.MachineControllerScriptDataService;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Physical inputs that excluded every allowed recipe in every group of one
 * completed factory search.
 */
public final class RecipeInputMiss {

    public enum Status {
        PENDING,
        UNCHANGED,
        STALE
    }

    private static final int WORK_PER_VISIT = 32;
    private static final int CONTENT_INTERVAL = 80;
    private final RecipePlanningHost.Factory factory;
    private final ServerLevel level;
    private final String threadId;
    private final RecipeCatalog catalog;
    private final StructureService.Registration registration;
    private final long structureRevision;
    private final Stamp scriptStamp;
    private final RecipeTicketProof.FactoryConfiguration configuration;
    private final List<RecipeHatchSnapshot> inputs = new LinkedList<>();
    private final List<RecipeTicketProof.GroupStamp> groups;

    private record ChannelAddress(BlockPos position, String channelId) {

        ChannelAddress(ResourceHatchComponent hatch) {
            this(hatch.host().getBlockPos(), hatch.id());
        }
    }

    private final Map<String, RecipeHatchSnapshot> inputById = new HashMap<>();
    private final Map<ChannelAddress, RecipeTicketProof.GroupStamp> inputChannels = new HashMap<>();
    private long nextCheck = Long.MIN_VALUE;
    private boolean scanning;
    private Iterator<RecipeHatchSnapshot> remainingInputs;
    private RecipeHatchSnapshot currentInput;
    private int slotIndex;
    private int groupIndex;

    private RecipeInputMiss(RecipePlanningHost.Factory factory, String threadId, RecipeCatalog catalog, RecipeTicketProof proof) {
        this.factory = factory;
        level = proof.level;
        this.threadId = threadId;
        this.catalog = catalog;
        registration = proof.registration;
        structureRevision = proof.structureRevision;
        scriptStamp = proof.scriptStamp;
        configuration = proof.configuration;
        groups = proof.groups;
    }

    static Capture begin(RecipeTicketProof proof, String threadId, RecipeCatalog catalog) {
        if (proof.configuration == null || !proof.configurationCurrent() || threadId == null || proof.configuration.threadId() != null && !threadId.equals(proof.configuration.threadId()) || proof.patternSources != null && proof.patternSources.hasGateways() || !PatternProductionService.hasObservedNoGateways(proof.factory)) {
            return null;
        }
        return new Capture(new RecipeInputMiss(proof.factory, threadId, catalog, proof), proof.hatches);
    }

    public static final class Capture {

        private final RecipeInputMiss miss;
        private final List<RecipeHatchSnapshot> hatches;
        private int hatchIndex;
        private int groupIndex;

        private Capture(RecipeInputMiss miss, List<RecipeHatchSnapshot> hatches) {
            this.miss = miss;
            this.hatches = hatches;
        }

        public int advance(int budget, long deadline) {
            int used = 0;
            while (used < budget && (deadline == Long.MAX_VALUE || System.nanoTime() - deadline < 0)) {
                if (hatchIndex < hatches.size()) {
                    var hatch = hatches.get(hatchIndex++);
                    if (hatch.kind() == HatchKind.ITEM_INPUT || hatch.kind() == HatchKind.FLUID_INPUT) {
                        miss.inputs.add(hatch);
                        // All tanks of one logical channel share a revision. Keep every tank for content scans.
                        miss.inputById.putIfAbsent(hatch.logicalPartId(), hatch);
                    }
                } else if (groupIndex < miss.groups.size()) {
                    var group = miss.groups.get(groupIndex++);
                    if (group.resources().spec().supportsInputGroup()) {
                        miss.inputChannels.put(new ChannelAddress(group.resources()), group);
                    }
                } else {
                    break;
                }
                used++;
            }
            return used;
        }

        public RecipeInputMiss result() {
            return hatchIndex == hatches.size() && groupIndex == miss.groups.size() ? miss : null;
        }
    }

    public boolean hatchChanged(ResourceHatchComponent hatch) {
        var group = inputChannels.get(new ChannelAddress(hatch));
        if (group == null) {
            return false;
        }
        if (group.resources() != hatch || group.revision() != hatch.host().inputGroup().revision()) {
            return true;
        }
        var input = inputById.get(group.part());
        return input != null && (input.revision() != hatch.resourceRevision() || input.inputGroup() != hatch.host().inputGroup().number());
    }

    public long nextCheck() {
        return nextCheck;
    }

    public Status advance(RecipeCatalog base, long now, int budget, long deadline) {
        if (!metadataCurrent(base)) {
            return Status.STALE;
        }
        if (!scanning && now < nextCheck) {
            return Status.UNCHANGED;
        }
        int remaining = Math.min(budget, WORK_PER_VISIT);
        while (remaining-- > 0 && (deadline == Long.MAX_VALUE || System.nanoTime() - deadline < 0)) {
            if (!scanning) {
                // An idle miss has no payment to authorize. Keep its identity and revision
                // fences without running the conservative production scan.
                if (!RecipeTicketProof.productionCurrent(factory, level, registration) || !factory.upgradeRestrictionsCurrent() || !PatternProductionService.hasObservedNoGateways(factory) || MachineRecipeService.catalogForFactory(factory, threadId, base).orElse(null) != catalog) {
                    return Status.STALE;
                }
                scanning = true;
                nextCheck = now + CONTENT_INTERVAL;
                remainingInputs = inputs.iterator();
                currentInput = null;
                slotIndex = 0;
                groupIndex = 0;
            } else if (currentInput != null || remainingInputs.hasNext()) {
                if (currentInput == null) {
                    currentInput = remainingInputs.next();
                }
                if (currentInput.kind() == HatchKind.ITEM_INPUT) {
                    if (!currentInput.itemInputSlotCurrent(level, slotIndex)) {
                        return Status.STALE;
                    }
                    if (++slotIndex < currentInput.itemSlotCount()) {
                        continue;
                    }
                    slotIndex = 0;
                } else if (!currentInput.matches(level)) {
                    return Status.STALE;
                }
                currentInput = null;
            } else if (groupIndex < groups.size()) {
                if (!groups.get(groupIndex++).current(level)) {
                    return Status.STALE;
                }
            } else {
                scanning = false;
                return metadataCurrent(base) ? Status.UNCHANGED : Status.STALE;
            }
        }
        return metadataCurrent(base) ? Status.PENDING : Status.STALE;
    }

    private boolean metadataCurrent(RecipeCatalog base) {
        var position = factory.structurePosition();
        return factory.structureLevel() == level && !factory.structureRemoved() && level.hasChunkAt(position) && level.getBlockEntity(position) == factory && catalog.root() == base && factory.structureRegistration() == registration && registration.verifier.revision() == structureRevision && configuration.current(factory) && scriptStamp != null && MachineControllerScriptDataService.stamp(factory, scriptStamp.includesData()) == scriptStamp && catalog.isCurrent();
    }
}
