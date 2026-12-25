package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.PortResourceAccess;
import com.lw.modularmachine.machine.component.ResourcePortHost;
import com.lw.modularmachine.machine.component.StorageComponent;
import com.lw.modularmachine.machine.network.NetworkPortResource;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredPort;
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
            var host = PortResourceAccess.loaded(level, channels.getFirst().position());
            if (host == null || host.portChannels().size() != channels.size()) {
                return false;
            }
            for (var binding : channels) {
                if (PortResourceAccess.channel(host, binding.channelId(), binding.kind()) == null) {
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

        boolean includes(PortKind kind) {
            return switch (this) {
                case ALL -> true;
                case COMPONENTS -> false;
                case OUTPUTS -> !kind.isInput() && kind != PortKind.ENERGY_OUTPUT;
                case ENERGY_INPUTS -> kind == PortKind.ENERGY_INPUT;
                case ENERGY_OUTPUTS -> kind == PortKind.ENERGY_OUTPUT;
                case ENERGY_IO -> kind == PortKind.ENERGY_INPUT || kind == PortKind.ENERGY_OUTPUT;
                case FLUID_INPUTS -> kind == PortKind.FLUID_INPUT;
                case CHEMICAL_INPUTS -> kind == PortKind.CHEMICAL_INPUT;
                case CHEMICAL_OUTPUTS -> kind == PortKind.CHEMICAL_OUTPUT;
                case CHEMICAL_IO -> kind == PortKind.CHEMICAL_INPUT || kind == PortKind.CHEMICAL_OUTPUT;
                case TICK_ITEMS -> kind == PortKind.ITEM_INPUT || kind == PortKind.ITEM_OUTPUT;
                case TICK_FLUIDS -> kind == PortKind.FLUID_INPUT || kind == PortKind.FLUID_OUTPUT;
            };
        }
    }

    static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner, CaptureMode mode) {
        return capture(owner, mode, false, null, null, true);
    }

    static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner, CaptureMode mode, RecipeTicketProof.PortImageFence portImageFence) {
        return capture(owner, mode, false, null, portImageFence, true);
    }

    static Optional<RecipeExecutionTicket> captureForSearch(StructureService.StructureSubject owner, boolean includeScriptData) {
        return capture(owner, CaptureMode.ALL, true, null, null, includeScriptData);
    }

    static Optional<RecipeExecutionTicket> recapture(RecipeTicketProof proof) {
        return capture(proof.owner, proof.mode, false, null, null, proof.includesScriptData());
    }

    static Optional<RecipeExecutionTicket> captureOutputs(StructureService.StructureSubject owner, Set<RequiredPort> required) {
        return capture(owner, CaptureMode.OUTPUTS, false, required == null ? null : Set.copyOf(required), null, true);
    }

    private static Optional<RecipeExecutionTicket> capture(StructureService.StructureSubject owner, CaptureMode mode, boolean factorySearch, Set<RequiredPort> required, RecipeTicketProof.PortImageFence portImageFence, boolean includeScriptData) {
        if (portImageFence != null) {
            portImageFence.beginValidation();
        }
        if (mode == CaptureMode.ALL && owner instanceof MachineControllerBlockEntity ordinary && owner.structureLevel() instanceof ServerLevel server) {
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
        var cache = owner instanceof FactoryControllerBlockEntity factory ? factory.tickResourceTickets() : null;
        PatternSearchSources sources = factorySearch && mode == CaptureMode.ALL ? PatternProductionService
                .discover(owner, level) : null;
        if (cache != null && (mode != CaptureMode.ALL || factorySearch)) {
            cache.beginTick(level.getGameTime());
            if (mode == CaptureMode.ALL) {
                var previous = cache.searchCapture(registration);
                if (previous != null) {
                    var next = previous.renewSearch(sources, includeScriptData);
                    if (next.structureRevision() == previous.structureRevision() && next.matchesLive()) {
                        return Optional.of(next);
                    }
                }
            } else {
                var reused = cache.current(mode, required, portImageFence);
                if (reused != null) {
                    return Optional.of(reused);
                }
            }
        }
        if (portImageFence != null) {
            portImageFence.beginValidation();
        }
        var ports = new ArrayList<RecipePortSnapshot>();
        var groups = new ArrayList<RecipeTicketProof.GroupStamp>();
        var stores = Collections.newSetFromMap(new IdentityHashMap<StorageComponent, Boolean>());
        var roles = registration.roles();
        List<Integer> indices = switch (mode) {
            case COMPONENTS -> List.of();
            case ENERGY_INPUTS, ENERGY_OUTPUTS, ENERGY_IO -> roles.energyPartIndices();
            default -> registration.pattern.recipePartIndices();
        };
        for (int index : indices) {
            ResourcePortHost host = null;
            for (var binding : roles.channels(index)) {
                var kind = binding.kind();
                if (required != null && !required.contains(new RequiredPort(kind, binding.selector()))) {
                    continue;
                }
                boolean contents = mode.includes(kind);
                boolean groupOnly = (mode == CaptureMode.TICK_ITEMS || mode == CaptureMode.TICK_FLUIDS) && (kind == PortKind.ITEM_INPUT || kind == PortKind.FLUID_INPUT || kind == PortKind.CHEMICAL_INPUT);
                if (!contents && !groupOnly) {
                    continue;
                }
                if (host == null) {
                    host = PortResourceAccess.loaded(level, binding.position());
                    if (host == null) {
                        return Optional.empty();
                    }
                }
                var channel = PortResourceAccess.channel(host, binding.channelId(), kind);
                if (channel == null || channel.resources().resourceTransactionInProgress() || !stores.add(channel.resources().storage())) {
                    return Optional.empty();
                }
                if (!contents || mode == CaptureMode.ALL) {
                    groups.add(new RecipeTicketProof.GroupStamp(binding.logicalId(), channel));
                }
                if (!contents) {
                    continue;
                }
                int tankCount = PortResourceAccess.require(kind.resource()).tanks().applyAsInt(channel);
                var images = cache != null && kind.resource() == ResourceType.ITEM ? cache.itemImages(registration, channel.resources()) : null;
                for (int tank = 0; tank < tankCount; tank++) {
                    ports.add(new RecipePortSnapshot(binding.logicalId(), binding.position(), channel, level, binding.selector(), tank, tankCount, images));
                }
            }
        }
        if (roles != registration.roles()) {
            return Optional.empty();
        }
        ports.sort(Comparator.comparing(RecipePortSnapshot::logicalPartId).thenComparingInt(RecipePortSnapshot::tankIndex));
        var proof = new RecipeTicketProof(owner, level, registration, ports, mode, groups, sources, includeScriptData);
        var ticket = new RecipeExecutionTicket(proof, required);
        if (!ticket.matchesLive(portImageFence)) {
            return Optional.empty();
        }
        if (cache != null && (mode != CaptureMode.ALL || factorySearch)) {
            cache.remember(mode, required, ticket);
        }
        return Optional.of(ticket);
    }

    static List<RecipePortSnapshot> patternPorts(ServerLevel level, CaptureMode mode, PatternInputSource source) {
        var capture = new PatternPorts(level, mode, source);
        while (!capture.complete()) {
            capture.advance(Integer.MAX_VALUE);
        }
        return capture.ports;
    }

    /**
     * Search pays for each distinct resource once, irrespective of its actual long
     * amount.
     */
    static final class PatternPorts {

        private final ServerLevel level;
        private final CaptureMode mode;
        private final PatternInputSource source;
        private final Iterator<Map.Entry<PatternResourceKey, Long>> rows;
        private final List<RecipePortSnapshot> result = new ArrayList<>();
        private final List<ItemStack> itemStacks = new ArrayList<>();
        private final List<Long> amounts = new ArrayList<>();
        private final List<PatternResourceKey> itemKeys = new ArrayList<>();
        private int fluidIndex;
        private int chemicalIndex;
        private List<RecipePortSnapshot> ports;

        PatternPorts(ServerLevel level, CaptureMode mode, PatternInputSource source) {
            this.level = level;
            this.mode = mode;
            this.source = source;
            rows = source.resources().entrySet().iterator();
        }

        boolean complete() {
            return ports != null;
        }

        List<RecipePortSnapshot> result() {
            return ports;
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
            if (!(mode.includes(PortKind.ITEM_INPUT) && kind == PortKind.ITEM_INPUT.resource() || mode.includes(PortKind.FLUID_INPUT) && kind == PortKind.FLUID_INPUT.resource() || mode.includes(PortKind.CHEMICAL_INPUT) && kind == PortKind.CHEMICAL_INPUT.resource())) {
                return;
            }
            var resource = entry.getKey().resource(level.registryAccess());
            switch (resource) {
                case NetworkPortResource.Item item -> {
                    itemStacks.add(item.stack());
                    amounts.add(entry.getValue());
                    itemKeys.add(entry.getKey());
                }
                case NetworkPortResource.Fluid fluid -> result.add(
                        new RecipePortSnapshot(
                                source,
                                PortKind.FLUID_INPUT,
                                fluidIndex++,
                                false,
                                List.of(),
                                List.of(),
                                List.of(entry.getKey()),
                                fluid.stack().copyWithAmount((int) Math.min(Integer.MAX_VALUE, entry.getValue())),
                                ChemicalStackData.EMPTY));
                case NetworkPortResource.Chemical chemical -> result.add(
                        new RecipePortSnapshot(
                                source,
                                PortKind.CHEMICAL_INPUT,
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
            if (mode.includes(PortKind.ITEM_INPUT)) {
                result.add(
                        new RecipePortSnapshot(
                                source,
                                PortKind.ITEM_INPUT,
                                0,
                                false,
                                itemStacks,
                                amounts,
                                itemKeys,
                                FluidStack.EMPTY,
                                ChemicalStackData.EMPTY));
                result.add(source.independentItemPort());
            }
            if (mode.includes(PortKind.FLUID_INPUT)) {
                result.add(
                        new RecipePortSnapshot(
                                source,
                                PortKind.FLUID_INPUT,
                                0,
                                true,
                                List.of(),
                                List.of(),
                                List.of(),
                                source.capturedIndependentFluid(),
                                ChemicalStackData.EMPTY));
            }
            ports = List.copyOf(result);
        }
    }
}
