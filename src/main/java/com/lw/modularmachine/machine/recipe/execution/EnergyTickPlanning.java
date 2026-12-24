package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.PortResourceAccess;
import com.lw.modularmachine.machine.structure.StructureRoles;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Budgeted detached planning for per-tick FE input and output. */
final class EnergyTickPlanning {

    enum InputStatus {
        NONE,
        READY,
        UNAVAILABLE,
        MISSING_PORT,
        INSUFFICIENT,
        STALE
    }

    record Result(
                  boolean pending,
                  EnergyOutputTransactions.Batch outputs,
                  RecipeExecutionTicket ticket,
                  List<EnergyDebit> debits,
                  InputStatus inputStatus) {

        Result {
            debits = List.copyOf(debits);
        }
    }

    private EnergyTickPlanning() {}

    static Result prepare(StructureService.StructureSubject owner, Object runContext, List<FrozenRecipeRun> runs) {
        if (!(owner.structureLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) {
            throw new IllegalStateException("FE tick planning outside server thread");
        }
        if (runs.isEmpty()) {
            throw new IllegalArgumentException("Cannot plan an empty FE run batch");
        }
        var work = TickOutputWork.forOwner(owner);
        var plan = visit(work, level.getGameTime(), runContext, runs);
        if (plan.pending() && plan.needsStructure() && work.remainingWork() > 0) {
            var registration = owner.structureRegistration();
            if (!RecipeTicketProof.productionCurrent(owner, level, registration)) {
                plan.captureUnavailable();
            } else {
                plan.attach(owner, level, registration);
                try {
                    if (plan.pending()) {
                        plan = visit(work, level.getGameTime(), runContext, runs);
                    }
                } finally {
                    plan.detach();
                }
            }
        }
        if (plan.pending()) {
            return pending();
        }
        RecipeExecutionTicket ticket = null;
        if (plan.requiresTicketValidation()) {
            // Detached allocation can finish on a later tick without another attach.
            if (!plan.sameStructure(owner.structureRegistration())) {
                return stale();
            }
            // The full commit ticket is captured once, after detached FE planning.
            ticket = RecipeResourceCapture.capture(owner, plan.captureMode(), plan).orElse(null);
            if (ticket == null) {
                if (plan.imageMismatch()) {
                    return stale();
                }
                plan.captureUnavailable();
                return plan.result(null);
            }
        }
        return plan.result(ticket);
    }

    private static Planning visit(TickOutputWork work, long now, Object runContext, List<FrozenRecipeRun> runs) {
        return work.visit(
                now,
                Planning.class,
                runs.getFirst().runId(),
                previous -> previous.matches(runContext),
                () -> new Planning(runContext, runs));
    }

    private static Result pending() {
        return new Result(
                true,
                EnergyOutputTransactions.prepared(EnergyOutputTransactions.Status.READY, null, List.of()),
                null,
                List.of(),
                InputStatus.NONE);
    }

    private static Result stale() {
        return new Result(
                false,
                EnergyOutputTransactions.prepared(EnergyOutputTransactions.Status.STALE, null, List.of()),
                null,
                List.of(),
                InputStatus.STALE);
    }

    /** One selector's detached demand. Each visit inspects at most one port. */
    static final class InputAllocation {

        private final String selector;
        private long remaining;
        private boolean found;

        InputAllocation(String selector, long amount) {
            this.selector = selector;
            remaining = amount;
        }

        long take(PortKind kind, String label, long extractable) {
            if (kind != PortKind.ENERGY_INPUT || !selector.equals(label)) {
                return 0;
            }
            found = true;
            long amount = Math.min(remaining, extractable);
            remaining -= amount;
            return amount;
        }

        InputStatus status() {
            if (remaining == 0) {
                return InputStatus.READY;
            }
            return found ? InputStatus.INSUFFICIENT : InputStatus.MISSING_PORT;
        }
    }

    private record PortImage(
                             Object address,
                             PortKind kind,
                             String selector,
                             long extractable,
                             long receivable,
                             long debit,
                             long credit) {

        private static PortImage capture(RecipePortSnapshot port) {
            return new PortImage(
                    port.detachedPhysicalIdentity(),
                    port.kind(),
                    port.selector(),
                    port.energyExtractable(),
                    port.energyReceivable(),
                    0,
                    0);
        }

        private boolean matches(RecipePortSnapshot port, boolean validateDebit) {
            return address.equals(port.detachedPhysicalIdentity()) && kind == port.kind() && selector.equals(port.selector()) && (!validateDebit || debit <= port.energyExtractable()) && (credit == 0 || credit <= port.energyReceivable());
        }

        private PortImage withDebit(long amount) {
            return new PortImage(address, kind, selector, extractable, receivable, amount, credit);
        }

        private PortImage withCredit(long amount) {
            return new PortImage(address, kind, selector, extractable, receivable, debit, amount);
        }
    }

    private record Allocation(int port, long amount) {}

    private static final class Planning implements TickOutputWork.Plan, RecipeTicketProof.PortImageFence {

        private enum Phase {
            RUNS,
            PART_SCAN,
            PART_SORT,
            PORTS,
            OUTPUTS,
            INPUTS,
            DONE
        }

        private final List<FrozenRecipeRun> runs;
        private final Object runContext;
        private final Map<String, Long> outputRequirements = new LinkedHashMap<>();
        private final Map<String, Long> inputRequirements = new LinkedHashMap<>();
        private final List<String> outputSelectors = new ArrayList<>();
        private final List<String> inputSelectors = new ArrayList<>();
        private final List<Integer> energyParts = new ArrayList<>();
        private final List<PortImage> ports = new ArrayList<>();
        private final List<Allocation> credits = new ArrayList<>();
        private final List<Allocation> debits = new ArrayList<>();
        private final Set<BlockPos> positions = new HashSet<>();
        private Phase phase = Phase.RUNS;
        private EnergyOutputTransactions.Status outputStatus = EnergyOutputTransactions.Status.READY;
        private InputStatus inputStatus = InputStatus.NONE;
        private WeakReference<StructureService.Registration> registration;
        private StructureRoles roles;
        private StructureService.Registration attachedRegistration;
        private ServerLevel attachedLevel;
        private int runIndex;
        private int partScanIndex;
        private int sortIndex = 1;
        private int sortCursor;
        private int sortValue;
        private boolean sorting;
        private int portIndex;
        private int tankIndex;
        private int selectorIndex;
        private long structureRevision = Long.MIN_VALUE;
        private long definitionEpoch = Long.MIN_VALUE;
        private long generation = Long.MIN_VALUE;
        private long remaining;
        private InputAllocation input;
        private boolean found;
        private boolean inputOverflow;
        private boolean imageMismatch;
        private long validationInputRemaining;

        private Planning(Object runContext, List<FrozenRecipeRun> runs) {
            this.runContext = runContext;
            this.runs = runs;
        }

        private boolean matches(Object currentContext) {
            return phase != Phase.DONE && runContext == currentContext;
        }

        private boolean needsStructure() {
            return phase != Phase.RUNS && phase != Phase.DONE && (!outputRequirements.isEmpty() || !inputRequirements.isEmpty());
        }

        private boolean requiresTicketValidation() {
            return (!outputRequirements.isEmpty() || !inputRequirements.isEmpty()) && outputStatus != EnergyOutputTransactions.Status.UNAVAILABLE && outputStatus != EnergyOutputTransactions.Status.STALE && inputStatus != InputStatus.UNAVAILABLE && inputStatus != InputStatus.STALE && structureRevision != Long.MIN_VALUE;
        }

        private RecipeResourceCapture.CaptureMode captureMode() {
            if (!outputRequirements.isEmpty() && !inputRequirements.isEmpty()) {
                return RecipeResourceCapture.CaptureMode.ENERGY_IO;
            }
            return outputRequirements
                    .isEmpty() ? RecipeResourceCapture.CaptureMode.ENERGY_INPUTS : RecipeResourceCapture.CaptureMode.ENERGY_OUTPUTS;
        }

        private void attach(StructureService.StructureSubject owner, ServerLevel level, StructureService.Registration fresh) {
            attachedRegistration = fresh;
            attachedLevel = level;
            if (!RecipeTicketProof.productionCurrent(owner, level, fresh)) {
                invalidate();
                return;
            }
            if (structureRevision == Long.MIN_VALUE) {
                registration = new WeakReference<>(fresh);
                roles = fresh.roles();
                structureRevision = fresh.verifier.revision();
                definitionEpoch = fresh.epoch();
                generation = fresh.generation();
            } else if (!sameStructure(fresh)) {
                invalidate();
            }
        }

        private boolean sameStructure(StructureService.Registration fresh) {
            return fresh != null && registration != null && registration.get() == fresh && roles == fresh.roles() && structureRevision == fresh.verifier.revision() && definitionEpoch == fresh.epoch() && generation == fresh.generation();
        }

        private void detach() {
            attachedRegistration = null;
            attachedLevel = null;
        }

        private void invalidate() {
            outputStatus = EnergyOutputTransactions.Status.STALE;
            inputStatus = InputStatus.STALE;
            phase = Phase.DONE;
            detach();
        }

        private void captureUnavailable() {
            if (!outputRequirements.isEmpty()) {
                outputStatus = EnergyOutputTransactions.Status.UNAVAILABLE;
            } else if (!inputRequirements.isEmpty()) {
                inputStatus = InputStatus.UNAVAILABLE;
            }
            phase = Phase.DONE;
            detach();
        }

        private boolean imageMismatch() {
            return imageMismatch;
        }

        @Override
        public int expectedPortCount() {
            return ports.size();
        }

        @Override
        public boolean matches(int index, RecipePortSnapshot port) {
            if (index < 0 || index >= ports.size() || !ports.get(index).matches(port, inputStatus == InputStatus.READY)) {
                return false;
            }
            if (inputStatus == InputStatus.INSUFFICIENT && port.kind() == PortKind.ENERGY_INPUT && port.selector().equals(inputSelectors.get(selectorIndex))) {
                validationInputRemaining -= Math.min(validationInputRemaining, port.energyExtractable());
            }
            return true;
        }

        @Override
        public void beginValidation() {
            imageMismatch = false;
            // A shortage must still cover the entire failed selector's demand. The
            // partial debit plan cannot prove failure after its empty ports are refilled.
            validationInputRemaining = inputStatus == InputStatus.INSUFFICIENT ? inputRequirements
                    .get(inputSelectors.get(selectorIndex)) : 0;
        }

        @Override
        public void reject() {
            imageMismatch = true;
        }

        private Result result(RecipeExecutionTicket fresh) {
            if (outputStatus == EnergyOutputTransactions.Status.STALE || inputStatus == InputStatus.STALE) {
                return EnergyTickPlanning.stale();
            }
            if (inputStatus == InputStatus.INSUFFICIENT && fresh != null && validationInputRemaining == 0) {
                return EnergyTickPlanning.stale();
            }
            var outputCredits = new ArrayList<EnergyOutputTransactions.Credit>();
            if (outputStatus == EnergyOutputTransactions.Status.READY && !outputRequirements.isEmpty() && fresh != null) {
                for (var credit : credits) {
                    outputCredits.add(new EnergyOutputTransactions.Credit(fresh.ports().get(credit.port()), credit.amount()));
                }
            }
            var outputTicket = outputRequirements.isEmpty() ? null : fresh;
            var outputs = EnergyOutputTransactions.prepared(outputStatus, outputTicket, outputCredits);
            var energyDebits = new ArrayList<EnergyDebit>();
            if (inputStatus == InputStatus.READY && fresh != null) {
                for (var debit : debits) {
                    energyDebits.add(new EnergyDebit(fresh.ports().get(debit.port()), debit.amount()));
                }
            }
            return new Result(false, outputs, fresh, energyDebits, inputStatus);
        }

        @Override
        public boolean pending() {
            return phase != Phase.DONE;
        }

        @Override
        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative FE planning work");
            }
            int used = 0;
            while (pending() && used < budget) {
                Phase before = phase;
                boolean consumed = switch (phase) {
                    case RUNS -> aggregateRun();
                    case PART_SCAN -> scanRecipePart();
                    case PART_SORT -> sortEnergyParts();
                    case PORTS -> capturePort();
                    case OUTPUTS -> planOutput();
                    case INPUTS -> planInput();
                    case DONE -> throw new IllegalStateException("Completed FE plan remained pending");
                };
                if (consumed) {
                    used++;
                } else if (phase == before) {
                    break;
                }
            }
            return used;
        }

        private boolean aggregateRun() {
            if (runIndex >= runs.size()) {
                if (outputRequirements.isEmpty()) {
                    if (inputOverflow) {
                        inputStatus = InputStatus.STALE;
                        phase = Phase.DONE;
                    } else if (inputRequirements.isEmpty()) {
                        phase = Phase.DONE;
                    } else {
                        phase = Phase.PART_SCAN;
                    }
                } else {
                    phase = Phase.PART_SCAN;
                }
                return false;
            }
            var run = runs.get(runIndex++);
            long output = run.nextEnergyOutput();
            if (output > 0) {
                try {
                    merge(outputRequirements, outputSelectors, run.selectors().energyOutput(), output);
                } catch (ArithmeticException overflow) {
                    outputStatus = EnergyOutputTransactions.Status.BLOCKED;
                    phase = Phase.DONE;
                    return true;
                }
            }
            if (run.energyPerTick() > 0 && !inputOverflow) {
                try {
                    merge(inputRequirements, inputSelectors, run.selectors().energyInput(), run.energyPerTick());
                } catch (ArithmeticException overflow) {
                    inputOverflow = true;
                    inputRequirements.clear();
                    inputSelectors.clear();
                }
            }
            return true;
        }

        private boolean scanRecipePart() {
            if (attachedRegistration == null) {
                return false;
            }
            var indices = roles.energyPartIndices();
            if (partScanIndex >= indices.size()) {
                phase = Phase.PART_SORT;
                sortIndex = 1;
                sortCursor = 0;
                return false;
            }
            int index = indices.get(partScanIndex++);
            var part = roles.part(index);
            var kind = part.rule().port();
            if (kind != null && captureMode().includes(kind)) {
                energyParts.add(index);
            }
            return true;
        }

        private boolean sortEnergyParts() {
            if (attachedRegistration == null) {
                return false;
            }
            if (sortIndex >= energyParts.size()) {
                phase = Phase.PORTS;
                return false;
            }
            if (!sorting) {
                sortValue = energyParts.get(sortIndex);
                sortCursor = sortIndex - 1;
                sorting = true;
            }
            if (sortCursor >= 0) {
                var parts = attachedRegistration.pattern.definition.parts();
                var prior = parts.get(energyParts.get(sortCursor));
                var current = parts.get(sortValue);
                if (prior.id().compareTo(current.id()) > 0) {
                    energyParts.set(sortCursor + 1, energyParts.get(sortCursor));
                    sortCursor--;
                    return true;
                }
            }
            energyParts.set(sortCursor + 1, sortValue);
            sortIndex++;
            sorting = false;
            return true;
        }

        private boolean capturePort() {
            if (attachedRegistration == null || attachedLevel == null) {
                return false;
            }
            if (portIndex >= energyParts.size()) {
                portIndex = 0;
                tankIndex = 0;
                if (!outputRequirements.isEmpty()) {
                    phase = Phase.OUTPUTS;
                    selectorIndex = 0;
                    remaining = outputRequirements.get(outputSelectors.getFirst());
                } else {
                    phase = Phase.INPUTS;
                    selectorIndex = 0;
                }
                return false;
            }
            int index = energyParts.get(portIndex);
            var part = roles.part(index);
            var kind = part.rule().port();
            var position = attachedRegistration.pattern.position(index);
            if (tankIndex == 0 && !positions.add(position.immutable())) {
                captureUnavailable();
                return true;
            }
            var port = PortResourceAccess.loaded(attachedLevel, position, kind);
            if (port == null || port.resources().resourceTransactionInProgress()) {
                captureUnavailable();
                return true;
            }
            int tankCount = PortResourceAccess.require(kind.resource()).tanks().applyAsInt(port);
            if (tankIndex >= tankCount) {
                portIndex++;
                tankIndex = 0;
                return true;
            }
            var snapshot = new RecipePortSnapshot(
                    part.id(),
                    position,
                    port,
                    attachedLevel,
                    part.selector(),
                    tankIndex,
                    tankCount,
                    null);
            ports.add(PortImage.capture(snapshot));
            tankIndex++;
            if (tankIndex >= tankCount) {
                portIndex++;
                tankIndex = 0;
            }
            return true;
        }

        private boolean planOutput() {
            if (selectorIndex >= outputSelectors.size()) {
                if (inputOverflow) {
                    inputStatus = InputStatus.STALE;
                    phase = Phase.DONE;
                } else if (inputRequirements.isEmpty()) {
                    phase = Phase.DONE;
                } else {
                    phase = Phase.INPUTS;
                    selectorIndex = 0;
                    portIndex = 0;
                }
                return false;
            }
            var selector = outputSelectors.get(selectorIndex);
            if (portIndex >= ports.size()) {
                finishOutputSelector();
                return false;
            }
            var port = ports.get(portIndex);
            int currentPort = portIndex++;
            if (port.kind() == PortKind.ENERGY_OUTPUT && port.selector().equals(selector)) {
                found = true;
                long amount = Math.min(remaining, port.receivable());
                if (amount > 0) {
                    credits.add(new Allocation(currentPort, amount));
                    ports.set(currentPort, port.withCredit(amount));
                    remaining -= amount;
                }
            }
            if (found && remaining == 0) {
                finishOutputSelector();
            }
            return true;
        }

        private void finishOutputSelector() {
            if (!found) {
                outputStatus = EnergyOutputTransactions.Status.MISSING_PORT;
                phase = Phase.DONE;
                return;
            }
            if (remaining > 0) {
                outputStatus = EnergyOutputTransactions.Status.BLOCKED;
                phase = Phase.DONE;
                return;
            }
            selectorIndex++;
            portIndex = 0;
            remaining = selectorIndex < outputSelectors.size() ? outputRequirements
                    .get(outputSelectors.get(selectorIndex)) : 0;
            found = false;
        }

        private boolean planInput() {
            if (selectorIndex >= inputSelectors.size()) {
                inputStatus = InputStatus.READY;
                phase = Phase.DONE;
                return false;
            }
            if (input == null) {
                var selector = inputSelectors.get(selectorIndex);
                input = new InputAllocation(selector, inputRequirements.get(selector));
            }
            if (portIndex >= ports.size()) {
                inputStatus = input.status();
                phase = Phase.DONE;
                return false;
            }
            int currentPort = portIndex++;
            var port = ports.get(currentPort);
            long amount = input.take(port.kind(), port.selector(), port.extractable());
            if (amount > 0) {
                debits.add(new Allocation(currentPort, amount));
                ports.set(currentPort, port.withDebit(amount));
            }
            if (input.status() == InputStatus.READY) {
                selectorIndex++;
                portIndex = 0;
                input = null;
            }
            return true;
        }

        private static void merge(Map<String, Long> values, List<String> keys, String key, long amount) {
            var previous = values.get(key);
            if (previous == null) {
                values.put(key, amount);
                keys.add(key);
            } else {
                values.put(key, Math.addExact(previous, amount));
            }
        }

        @Override
        public void close() {
            detach();
            ports.clear();
            energyParts.clear();
            positions.clear();
            credits.clear();
            debits.clear();
            outputRequirements.clear();
            inputRequirements.clear();
            outputSelectors.clear();
            inputSelectors.clear();
            registration = null;
            detach();
            phase = Phase.DONE;
        }
    }
}
