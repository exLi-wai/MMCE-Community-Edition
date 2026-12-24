package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;

import net.minecraft.core.HolderLookup;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Detached startup reservation; the existing start transaction owns payment.
 */
final class StartupFluidAllocation {

    enum Status {
        PENDING,
        READY,
        INSUFFICIENT,
        STALE
    }

    record Debit(RecipePortSnapshot port, FluidStack amount) {}

    record Progress(Status status, List<Debit> debits, int workUsed) {

        Progress {
            debits = List.copyOf(debits);
            if (status == null || workUsed < 0 || status != Status.READY && !debits.isEmpty()) {
                throw new IllegalArgumentException("Invalid startup fluid progress");
            }
        }
    }

    private record Image(
                         Object address,
                         String part,
                         long revision,
                         int inputGroup,
                         String selector,
                         FluidResourceKey resource,
                         long amount,
                         long capacity) {}

    private record Reserved(long revision, FluidResourceKey resource, long captured, long amount) {}

    private record Selected(int port, FluidResourceKey resource, int amount) {}

    private StartupFluidAllocation() {}

    /**
     * Retains only detached images and frozen declarations between visits. Full
     * demand and sampled payment reserve the same physical addresses in separate
     * passes, preserving the original row and port order without pairing rows
     * omitted by sampling. The final fresh authorization remains synchronous.
     */
    static final class Planning implements AutoCloseable {

        private enum Phase {
            CAPTURE,
            FULL_ROW,
            FULL_PORT,
            FULL_SLICE,
            SAMPLED_ROW,
            SAMPLED_PORT,
            SAMPLED_SLICE
        }

        private final long structureRevision;
        private final long definitionEpoch;
        private final int inputGroup;
        private final int portCount;
        private final PatternRunSources.Binding pattern;
        private final HolderLookup.Provider registries;
        private final boolean aggregate;
        private final boolean empty;
        private MachineRecipe definition;
        private List<PreparedRecipeStart> starts;
        private List<Image> images = new ArrayList<>();
        private Map<Object, Reserved> fullReserved = new HashMap<>();
        private Map<Object, Reserved> reserved = new HashMap<>();
        private List<Selected> selected = new ArrayList<>();
        private FluidResourceKey rowResource;
        private String rowSelector;
        private long remaining;
        private long available;
        private Phase phase = Phase.CAPTURE;
        private Status status = Status.PENDING;
        private int captureIndex;
        private int rowIndex;
        private int runIndex;
        private int portIndex;
        private int selectedPort;
        private boolean closed;
        // Only the active call may retain a world-bearing ticket.
        private RecipeExecutionTicket fresh;

        Planning(RecipeExecutionTicket ticket, MachineRecipe definition, List<PreparedRecipeStart> starts, boolean aggregate) {
            if (definition == null || starts.isEmpty() || aggregate && starts.size() != 1 || !aggregate && starts.stream().anyMatch(start -> start.run().parallelInstances() != 1)) {
                throw new IllegalArgumentException("Invalid startup fluid batch");
            }
            structureRevision = ticket.structureRevision();
            definitionEpoch = ticket.definitionEpoch();
            inputGroup = ticket.inputGroup();
            portCount = ticket.ports().size();
            pattern = pattern(ticket);
            registries = ticket.level().registryAccess();
            this.definition = definition;
            this.starts = List.copyOf(starts);
            this.aggregate = aggregate;
            empty = definition.fluidInputRequirements().isEmpty() && starts.stream().allMatch(start -> start.fluidInputClaims().isEmpty());
            if (empty) {
                status = Status.READY;
            }
        }

        boolean matches(RecipeExecutionTicket ticket, MachineRecipe actual, List<PreparedRecipeStart> current, boolean actualAggregate) {
            if (closed || status == Status.STALE || definition != actual || aggregate != actualAggregate || structureRevision != ticket.structureRevision() || definitionEpoch != ticket.definitionEpoch() || portCount != ticket.ports().size() || inputGroup != ticket.inputGroup() || !Objects.equals(pattern, pattern(ticket)) || starts.size() != current.size()) {
                return false;
            }
            for (int index = 0; index < starts.size(); index++) {
                var previous = starts.get(index).run();
                var next = current.get(index).run();
                if (!previous.runId().equals(next.runId()) || previous.parallelInstances() != next.parallelInstances()) {
                    return false;
                }
            }
            return true;
        }

        Progress advance(RecipeExecutionTicket ticket, int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed startup fluid plan or negative work");
            }
            ticket.requireServerThread();
            if (!matches(ticket, definition, starts, aggregate)) {
                status = Status.STALE;
                return new Progress(status, List.of(), 0);
            }
            fresh = ticket;
            int used = 0;
            try {
                while (status == Status.PENDING && used < budget) {
                    used++;
                    switch (phase) {
                        case CAPTURE -> capturePort();
                        case FULL_ROW -> beginFullRow();
                        case SAMPLED_ROW -> beginSampledRow();
                        case FULL_PORT, SAMPLED_PORT -> findPort();
                        case FULL_SLICE, SAMPLED_SLICE -> reserveSlice();
                    }
                }
                if (status == Status.PENDING || status == Status.STALE) {
                    return new Progress(status, List.of(), used);
                }
                return prepared(used);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            } finally {
                fresh = null;
            }
        }

        private static PatternRunSources.Binding pattern(RecipeExecutionTicket ticket) {
            return ticket.patternSource() == null ? null : PatternRunSources.Binding.capture(ticket.patternSource());
        }

        private Image image(RecipePortSnapshot port) {
            var fluid = port.fluid();
            return new Image(
                    port.detachedPhysicalIdentity(),
                    port.partId(),
                    port.revision(),
                    port.inputGroup(),
                    port.selector(),
                    fluid.isEmpty() ? null : new FluidResourceKey(fluid, registries),
                    port.fluidAmount(),
                    port.capacity());
        }

        private void capturePort() {
            if (captureIndex == fresh.ports().size()) {
                phase = Phase.FULL_ROW;
                return;
            }
            var port = fresh.ports().get(captureIndex++);
            if (port.kind() == PortKind.FLUID_INPUT) {
                images.add(image(port));
            }
        }

        private void beginFullRow() {
            var requirements = definition.fluidInputRequirements();
            if (rowIndex == requirements.size()) {
                fullReserved = reserved;
                reserved = new HashMap<>();
                rowIndex = 0;
                phase = Phase.SAMPLED_ROW;
                return;
            }
            var row = requirements.get(rowIndex++);
            int repetitions = starts.size();
            if (aggregate) {
                repetitions = row.parallelUnaffected() ? 1 : starts.getFirst().run().parallelInstances();
            }
            beginRow(row, repetitions);
            phase = Phase.FULL_PORT;
        }

        private void beginSampledRow() {
            if (runIndex == starts.size()) {
                status = Status.READY;
                return;
            }
            var requirements = starts.get(runIndex).fluidInputClaims();
            if (rowIndex == requirements.size()) {
                runIndex++;
                rowIndex = 0;
                return;
            }
            beginRow(requirements.get(rowIndex++), 1);
            phase = Phase.SAMPLED_PORT;
        }

        private void beginRow(FluidRequirement row, int repetitions) {
            var fluid = row.stack();
            rowResource = new FluidResourceKey(fluid, registries);
            rowSelector = row.selector(definition.selectors().fluidInput());
            remaining = Math.multiplyExact((long) fluid.getAmount(), repetitions);
            portIndex = 0;
        }

        private void findPort() {
            boolean sampled = phase == Phase.SAMPLED_PORT;
            if (portIndex == images.size()) {
                status = sampled ? Status.STALE : Status.INSUFFICIENT;
                return;
            }
            selectedPort = portIndex++;
            var supply = images.get(selectedPort);
            if (!supply.selector().equals(rowSelector) || !Objects.equals(supply.resource(), rowResource)) {
                return;
            }
            var previous = reserved.get(supply.address());
            if (previous != null && (previous.revision() != supply.revision() || previous.captured() != supply.amount() || !Objects.equals(previous.resource(), supply.resource()))) {
                status = Status.STALE;
                return;
            }
            available = Math.max(0, supply.amount() - (previous == null ? 0 : previous.amount()));
            if (available > 0) {
                phase = sampled ? Phase.SAMPLED_SLICE : Phase.FULL_SLICE;
            }
        }

        private void reserveSlice() {
            boolean sampled = phase == Phase.SAMPLED_SLICE;
            var supply = images.get(selectedPort);
            int take = (int) Math.min(Integer.MAX_VALUE, Math.min(remaining, available));
            var previous = reserved.get(supply.address());
            long already = previous == null ? 0 : previous.amount();
            reserved.put(
                    supply.address(),
                    new Reserved(supply.revision(), supply.resource(), supply.amount(), Math.addExact(already, take)));
            if (sampled) {
                selected.add(new Selected(selectedPort, rowResource, take));
            }
            remaining -= take;
            available -= take;
            if (remaining == 0) {
                rowResource = null;
                rowSelector = null;
                phase = sampled ? Phase.SAMPLED_ROW : Phase.FULL_ROW;
            } else if (available == 0) {
                phase = sampled ? Phase.SAMPLED_PORT : Phase.FULL_PORT;
            }
        }

        private Progress prepared(int used) {
            if (empty) {
                return new Progress(Status.READY, List.of(), used);
            }
            var ports = new ArrayList<RecipePortSnapshot>();
            var current = new HashMap<Object, Image>();
            for (var port : fresh.ports()) {
                if (port.kind() == PortKind.FLUID_INPUT) {
                    if (ports.size() == images.size()) {
                        return stale(used);
                    }
                    var before = images.get(ports.size());
                    var supply = image(port);
                    if (!Objects.equals(before.address(), supply.address()) || !before.part().equals(supply.part()) || before.inputGroup() != supply.inputGroup() || !before.selector().equals(supply.selector())) {
                        return stale(used);
                    }
                    var previous = current.putIfAbsent(supply.address(), supply);
                    if (previous != null && (previous.revision() != supply.revision() || previous.amount() != supply.amount() || !Objects.equals(previous.resource(), supply.resource()))) {
                        return stale(used);
                    }
                    ports.add(port);
                }
            }
            if (ports.size() != images.size()) {
                return stale(used);
            }
            if (status != Status.READY) {
                return new Progress(status, List.of(), used);
            }
            if (!reservationsFit(fullReserved, current) || !reservationsFit(reserved, current)) {
                return stale(used);
            }
            var debits = new ArrayList<Debit>(selected.size());
            for (var debit : selected) {
                debits.add(new Debit(ports.get(debit.port()), debit.resource().amount(debit.amount())));
            }
            return new Progress(Status.READY, debits, used);
        }

        private boolean reservationsFit(Map<Object, Reserved> reservations, Map<Object, Image> current) {
            for (var entry : reservations.entrySet()) {
                var supply = current.get(entry.getKey());
                var required = entry.getValue();
                if (supply == null || !Objects.equals(required.resource(), supply.resource()) || supply.amount() < required.amount()) {
                    return false;
                }
            }
            return true;
        }

        private Progress stale(int used) {
            status = Status.STALE;
            return new Progress(status, List.of(), used);
        }

        @Override
        public void close() {
            closed = true;
            fresh = null;
            definition = null;
            starts = List.of();
            images = List.of();
            fullReserved.clear();
            reserved.clear();
            selected = List.of();
            rowResource = null;
            rowSelector = null;
        }
    }
}
