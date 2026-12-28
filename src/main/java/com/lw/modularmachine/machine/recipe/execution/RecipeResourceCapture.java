package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.component.StorageComponent;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.execution.RecipeTicketProof.FactoryConfiguration;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureRoles.ChannelBinding;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Main-thread physical capture and pattern views; final ticket validation
 * remains mandatory.
 */
final class RecipeResourceCapture {

    private RecipeResourceCapture() {}

    /** Frozen declarations survive a reload. Only the currently loaded host can prove its channels. */
    static boolean compositesAvailable(StructureService.Registration registration, List<List<ChannelBinding>> composites) {
        if (!(registration.controller.structureLevel() instanceof ServerLevel level)) {
            return false;
        }
        ServerThreadGuard.require(level, "Frozen recipe port binding");
        for (var channels : composites) {
            var host = HatchResourceAccess.loaded(level, channels.getFirst().position());
            if (host == null || host.hatchChannels().size() != channels.size()) {
                return false;
            }
            for (var binding : channels) {
                if (HatchResourceAccess.channel(host, binding.channelId(), binding.kind()) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    enum CaptureMode {

        ALL,
        COMPONENTS,
        OUTPUTS,
        ENERGY_INPUTS,
        ENERGY_OUTPUTS,
        FLUID_INPUTS,
        CHEMICAL_INPUTS,
        CHEMICAL_OUTPUTS,
        CHEMICAL_IO,
        TICK_ITEMS,
        TICK_FLUIDS,
        ENERGY_IO;

        boolean includes(HatchKind kind) {
            return switch (this) {
                case ALL -> true;
                case COMPONENTS -> false;
                case OUTPUTS -> !kind.isInput() && kind != HatchKind.ENERGY_OUTPUT;
                case ENERGY_INPUTS -> kind == HatchKind.ENERGY_INPUT;
                case ENERGY_OUTPUTS -> kind == HatchKind.ENERGY_OUTPUT;
                case ENERGY_IO -> kind == HatchKind.ENERGY_INPUT || kind == HatchKind.ENERGY_OUTPUT;
                case FLUID_INPUTS -> kind == HatchKind.FLUID_INPUT;
                case CHEMICAL_INPUTS -> kind == HatchKind.CHEMICAL_INPUT;
                case CHEMICAL_OUTPUTS -> kind == HatchKind.CHEMICAL_OUTPUT;
                case CHEMICAL_IO -> kind == HatchKind.CHEMICAL_INPUT || kind == HatchKind.CHEMICAL_OUTPUT;
                case TICK_ITEMS -> kind == HatchKind.ITEM_INPUT || kind == HatchKind.ITEM_OUTPUT;
                case TICK_FLUIDS -> kind == HatchKind.FLUID_INPUT || kind == HatchKind.FLUID_OUTPUT;
            };
        }
    }

    static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner, CaptureMode mode) {
        return capture(owner, mode, false, null, null, true, null);
    }

    static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner, CaptureMode mode, RecipeTicketProof.HatchImageFence hatchImageFence) {
        return capture(owner, mode, false, null, hatchImageFence, true, null);
    }

    static Optional<RecipeExecutionTicket> captureForSearch(StructureService.StructureSubject owner, boolean includeScriptData, String threadId) {
        return capture(owner, CaptureMode.ALL, true, null, null, includeScriptData, threadId);
    }

    static Optional<RecipeExecutionTicket> recapture(RecipeTicketProof proof) {
        String threadId = proof.configuration == null ? null : proof.configuration.threadId();
        return capture(proof.owner, proof.mode, false, null, null, proof.includesScriptData(), threadId)
                .filter(ticket -> proof.configurationCurrent());
    }

    static Optional<RecipeExecutionTicket> captureOutputs(StructureService.StructureSubject owner, Set<RequiredHatch> required) {
        return capture(owner, CaptureMode.OUTPUTS, false, required == null ? null : Set.copyOf(required), null, true, null);
    }

    private static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner, CaptureMode mode, boolean factorySearch, Set<RequiredHatch> required, RecipeTicketProof.HatchImageFence hatchImageFence, boolean includeScriptData, String threadId) {
        if (hatchImageFence != null) {
            hatchImageFence.beginValidation();
        }
        if (mode == CaptureMode.ALL && owner instanceof RecipePlanningHost.Ordinary ordinary && owner.structureLevel() instanceof ServerLevel server) {
            ServerThreadGuard.require(server, "Ordinary upgrade source capture");
            ordinary.refreshUpgradeSources();
        }
        if (!(owner.structureLevel() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        ServerThreadGuard.require(level, "Recipe resource access");
        var registration = owner.structureRegistration();
        if (!RecipeTicketProof.productionCurrent(owner, level, registration)) {
            return Optional.empty();
        }
        var factory = owner instanceof RecipePlanningHost.Factory host ? host : null;
        var configuration = mode == CaptureMode.ALL && factory != null ? new FactoryConfiguration(threadId, factory.threadConfigurationRevision(threadId)) : null;
        var cache = factory == null ? null : factory.tickResourceTickets();
        PatternSearchSources sources = factorySearch && mode == CaptureMode.ALL ? PatternProductionService
                .discover(owner, level) : null;
        if (cache != null && (mode != CaptureMode.ALL || factorySearch)) {
            cache.beginTick(level.getGameTime());
            if (mode == CaptureMode.ALL) {
                var previous = cache.searchCapture(registration);
                if (previous != null) {
                    var next = previous.renewSearch(sources, includeScriptData, configuration);
                    if (next.structureRevision() == previous.structureRevision() && next.matchesLive()) {
                        return Optional.of(next);
                    }
                }
            } else {
                var reused = cache.current(mode, required, hatchImageFence);
                if (reused != null) {
                    return Optional.of(reused);
                }
            }
        }
        if (hatchImageFence != null) {
            hatchImageFence.beginValidation();
        }
        var hatches = new ArrayList<RecipeHatchSnapshot>();
        var groups = new ArrayList<RecipeTicketProof.GroupStamp>();
        var stores = Collections.newSetFromMap(new IdentityHashMap<StorageComponent, Boolean>());
        var roles = registration.roles();
        List<Integer> indices = switch (mode) {
            case COMPONENTS -> List.of();
            case ENERGY_INPUTS, ENERGY_OUTPUTS, ENERGY_IO -> roles.energyPartIndices();
            default -> registration.pattern.recipePartIndices();
        };
        for (int index : indices) {
            ResourceHatchHost host = null;
            for (var binding : roles.channels(index)) {
                var kind = binding.kind();
                if (required != null && !required.contains(new RequiredHatch(kind, binding.selector()))) {
                    continue;
                }
                boolean contents = mode.includes(kind);
                boolean groupOnly = (mode == CaptureMode.TICK_ITEMS || mode == CaptureMode.TICK_FLUIDS) && (kind == HatchKind.ITEM_INPUT || kind == HatchKind.FLUID_INPUT || kind == HatchKind.CHEMICAL_INPUT);
                if (!contents && !groupOnly) {
                    continue;
                }
                if (host == null) {
                    host = HatchResourceAccess.loaded(level, binding.position());
                    if (host == null) {
                        return Optional.empty();
                    }
                }
                var channel = HatchResourceAccess.channel(host, binding.channelId(), kind);
                if (channel == null || channel.resources().resourceTransactionInProgress() || !stores.add(channel.resources().storage())) {
                    return Optional.empty();
                }
                if (!contents || mode == CaptureMode.ALL) {
                    groups.add(new RecipeTicketProof.GroupStamp(binding.logicalId(), channel));
                }
                if (!contents) {
                    continue;
                }
                int tankCount = channel.resources().tankCount();
                var images = cache != null && kind.resource() == ResourceType.ITEM ? cache.itemImages(registration, channel.resources()) : null;
                for (int tank = 0; tank < tankCount; tank++) {
                    hatches.add(new RecipeHatchSnapshot(binding.logicalId(), binding.position(), channel, level, binding.selector(), tank, tankCount, images));
                }
            }
        }
        if (roles != registration.roles()) {
            return Optional.empty();
        }
        hatches.sort(Comparator.comparing(RecipeHatchSnapshot::logicalPartId).thenComparingInt(RecipeHatchSnapshot::tankIndex));
        var proof = new RecipeTicketProof(owner, level, registration, hatches, mode, groups, sources, includeScriptData, configuration);
        var ticket = new RecipeExecutionTicket(proof, required);
        if (!ticket.matchesLive(hatchImageFence)) {
            return Optional.empty();
        }
        if (cache != null && (mode != CaptureMode.ALL || factorySearch)) {
            cache.remember(mode, required, ticket);
        }
        return Optional.of(ticket);
    }

    static List<RecipeHatchSnapshot> patternHatches(ServerLevel level, CaptureMode mode, PatternInputSource source) {
        var capture = new PatternHatches(level, mode, source);
        while (!capture.complete()) {
            capture.advance(Integer.MAX_VALUE);
        }
        return capture.hatches;
    }

    /**
     * Search pays for each distinct resource once, irrespective of its actual long
     * amount.
     */
    static final class PatternHatches {

        private final ServerLevel level;
        private final CaptureMode mode;
        private final PatternInputSource source;
        private final Iterator<Map.Entry<PatternResourceKey, Long>> rows;
        private final List<RecipeHatchSnapshot> result = new ArrayList<>();
        private final List<ItemStack> itemStacks = new ArrayList<>();
        private final List<Long> amounts = new ArrayList<>();
        private final List<PatternResourceKey> itemKeys = new ArrayList<>();
        private int fluidIndex;
        private int chemicalIndex;
        private List<RecipeHatchSnapshot> hatches;

        PatternHatches(ServerLevel level, CaptureMode mode, PatternInputSource source) {
            this.level = level;
            this.mode = mode;
            this.source = source;
            rows = source.resources().entrySet().iterator();
        }

        boolean complete() {
            return hatches != null;
        }

        List<RecipeHatchSnapshot> result() {
            return hatches;
        }

        int advance(int budget) {
            int used = 0;
            while (used < budget && !complete()) {
                used++;
                if (rows.hasNext()) {
                    add(rows.next());
                } else {
                    finish();
                }
            }
            return used;
        }

        private void add(Map.Entry<PatternResourceKey, Long> entry) {
            var kind = entry.getKey().kind();
            if (!(mode.includes(HatchKind.ITEM_INPUT) && kind == HatchKind.ITEM_INPUT.resource() || mode.includes(HatchKind.FLUID_INPUT) && kind == HatchKind.FLUID_INPUT.resource() || mode.includes(HatchKind.CHEMICAL_INPUT) && kind == HatchKind.CHEMICAL_INPUT.resource())) {
                return;
            }
            var resource = entry.getKey().resource(level.registryAccess());
            switch (resource) {
                case NetworkHatchResource.Item item -> {
                    itemStacks.add(item.stack());
                    amounts.add(entry.getValue());
                    itemKeys.add(entry.getKey());
                }
                case NetworkHatchResource.Fluid fluid -> result.add(
                        new RecipeHatchSnapshot(
                                source,
                                HatchKind.FLUID_INPUT,
                                fluidIndex++,
                                false,
                                List.of(),
                                List.of(),
                                List.of(entry.getKey()),
                                fluid.stack().copyWithAmount((int) Math.min(Integer.MAX_VALUE, entry.getValue())),
                                ChemicalStackData.EMPTY));
                case NetworkHatchResource.Chemical chemical -> result.add(
                        new RecipeHatchSnapshot(
                                source,
                                HatchKind.CHEMICAL_INPUT,
                                chemicalIndex++,
                                false,
                                List.of(),
                                List.of(),
                                List.of(entry.getKey()),
                                FluidStack.EMPTY,
                                new ChemicalStackData(chemical.id(), entry.getValue())));
                default -> throw new IllegalArgumentException("No pattern input adapter for resource: " + resource.kind().id());
            }
        }

        private void finish() {
            if (mode.includes(HatchKind.ITEM_INPUT)) {
                result.add(
                        new RecipeHatchSnapshot(
                                source,
                                HatchKind.ITEM_INPUT,
                                0,
                                false,
                                itemStacks,
                                amounts,
                                itemKeys,
                                FluidStack.EMPTY,
                                ChemicalStackData.EMPTY));
                result.add(source.independentItemHatch());
            }
            if (mode.includes(HatchKind.FLUID_INPUT)) {
                result.add(
                        new RecipeHatchSnapshot(
                                source,
                                HatchKind.FLUID_INPUT,
                                0,
                                true,
                                List.of(),
                                List.of(),
                                List.of(),
                                source.capturedIndependentFluid(),
                                ChemicalStackData.EMPTY));
            }
            hatches = List.copyOf(result);
        }
    }
}
