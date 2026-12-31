package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.structure.StructureRoles;
import com.lw.modularmachine.machine.structure.StructureService;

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
        MISSING_HATCH,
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
                plan.invalidate();
                return stale();
            }
            // The full commit ticket is captured once, after detached FE planning.
            ticket = RecipeResourceCapture.capture(owner, plan.captureMode(), plan).orElse(null);
            if (ticket == null) {
                if (plan.imageMismatch()) {
                    plan.invalidate();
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
                previous -> previous.matches(runContext, runs, work),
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

    /** One selector's detached demand. Each visit inspects at most one hatch. */
    static final class InputAllocation {

        private final String selector;
        private long remaining;
        private boolean found;

        InputAllocation(String selector, long amount) {
            this.selector = selector;
            remaining = amount;
        }

        long take(HatchKind kind, String label, long extractable) {
            if (kind != HatchKind.ENERGY_INPUT || !selector.equals(label)) {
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
            return found ? InputStatus.INSUFFICIENT : InputStatus.MISSING_HATCH;
        }
    }

    private record HatchImage(
                              Object address,
                              HatchKind kind,
                              String selector,
                              long extractable,
                              long receivable,
                              long debit,
                              long credit) {

        private static HatchImage capture(RecipeHatchSnapshot hatch) {
            return new HatchImage(
                    hatch.detachedPhysicalIdentity(),
                    hatch.kind(),
                    hatch.selector(),
                    hatch.energyExtractable(),
                    hatch.energyReceivable(),
                    0,
                    0);
        }

        private boolean matches(RecipeHatchSnapshot hatch, boolean validateDebit) {
            return address.equals(hatch.detachedPhysicalIdentity()) && kind == hatch.kind() && selector.equals(hatch.selector()) && (!validateDebit || debit <= hatch.energyExtractable()) && (credit == 0 || credit <= hatch.energyReceivable());
        }

        private HatchImage withDebit(long amount) {
            return new HatchImage(address, kind, selector, extractable, receivable, amount, credit);
        }

        private HatchImage withCredit(long amount) {
            return new HatchImage(address, kind, selector, extractable, receivable, debit, amount);
        }
    }

    private record Allocation(int hatch, long amount) {}

    private static final class Planning implements TickOutputWork.Plan, RecipeTicketProof.HatchImageFence {

        private enum Phase {
            RUNS,
            PART_SCAN,
            PART_SORT,
            HATCHES,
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
        private final List<StructureRoles.ChannelBinding> energyParts = new ArrayList<>();
        private final List<HatchImage> hatches = new ArrayList<>();
        private final List<Allocation> credits = new ArrayList<>();
        private final List<Allocation> debits = new ArrayList<>();
        private final Set<Object> stores = new HashSet<>();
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
        private StructureRoles.ChannelBinding sortValue;
        private boolean sorting;
        private int hatchIndex;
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

        private boolean matches(Object currentContext, List<FrozenRecipeRun> currentRuns, TickOutputWork work) {
            if (runContext != currentContext || !runs.equals(currentRuns)) {
                return false;
            }
            if (phase != Phase.DONE) {
                return true;
            }
            // Keep only the detached allocation while other resources finish. A
            // fresh ticket still verifies hatch identity, credits and shortage.
            return outputStatus == EnergyOutputTransactions.Status.READY && switch (inputStatus) {
                case NONE, READY, INSUFFICIENT -> work.hasPendingResources(runs);
                default -> false;
            };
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
        public int expectedHatchCount() {
            return hatches.size();
        }

        @Override
        public boolean matches(int index, RecipeHatchSnapshot hatch) {
            if (index < 0 || index >= hatches.size() || !hatches.get(index).matches(hatch, inputStatus == InputStatus.READY)) {
                return false;
            }
            if (inputStatus == InputStatus.INSUFFICIENT && hatch.kind() == HatchKind.ENERGY_INPUT && hatch.selector().equals(inputSelectors.get(selectorIndex))) {
                validationInputRemaining -= Math.min(validationInputRemaining, hatch.energyExtractable());
            }
            return true;
        }

        @Override
        public void beginValidation() {
            imageMismatch = false;
            // A shortage must still cover the entire failed selector's demand. The
            // partial debit plan cannot prove failure after its empty hatches are refilled.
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
                invalidate();
                return EnergyTickPlanning.stale();
            }
            var outputCredits = new ArrayList<EnergyOutputTransactions.Credit>();
            if (outputStatus == EnergyOutputTransactions.Status.READY && !outputRequirements.isEmpty() && fresh != null) {
                for (var credit : credits) {
                    outputCredits.add(new EnergyOutputTransactions.Credit(fresh.hatches().get(credit.hatch()), credit.amount()));
                }
            }
            var outputTicket = outputRequirements.isEmpty() ? null : fresh;
            var outputs = EnergyOutputTransactions.prepared(outputStatus, outputTicket, outputCredits);
            var energyDebits = new ArrayList<EnergyDebit>();
            if (inputStatus == InputStatus.READY && fresh != null) {
                for (var debit : debits) {
                    energyDebits.add(new EnergyDebit(fresh.hatches().get(debit.hatch()), debit.amount()));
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
                    case HATCHES -> captureHatch();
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
            for (var channel : roles.channels(index)) {
                if (captureMode().includes(channel.kind())) {
                    energyParts.add(channel);
                }
            }
            return true;
        }

        private boolean sortEnergyParts() {
            if (attachedRegistration == null) {
                return false;
            }
            if (sortIndex >= energyParts.size()) {
                phase = Phase.HATCHES;
                return false;
            }
            if (!sorting) {
                sortValue = energyParts.get(sortIndex);
                sortCursor = sortIndex - 1;
                sorting = true;
            }
            if (sortCursor >= 0) {
                var prior = energyParts.get(sortCursor);
                if (prior.logicalId().compareTo(sortValue.logicalId()) > 0) {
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

        private boolean captureHatch() {
            if (attachedRegistration == null || attachedLevel == null) {
                return false;
            }
            if (hatchIndex >= energyParts.size()) {
                hatchIndex = 0;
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
            var binding = energyParts.get(hatchIndex++);
            var host = HatchResourceAccess.loaded(attachedLevel, binding.position());
            var channel = host == null ? null : HatchResourceAccess.channel(host, binding.channelId(), binding.kind());
            if (channel == null || channel.resources().resourceTransactionInProgress()) {
                captureUnavailable();
                return true;
            }
            // Each energy channel owns one buffer. A yielding cursor retains only weak physical addresses.
            var snapshot = new RecipeHatchSnapshot(
                    binding.logicalId(), binding.position(), channel, attachedLevel, binding.selector(), 0, 1, null);
            var image = HatchImage.capture(snapshot);
            if (!stores.add(image.address())) {
                captureUnavailable();
                return true;
            }
            hatches.add(image);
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
                    hatchIndex = 0;
                }
                return false;
            }
            var selector = outputSelectors.get(selectorIndex);
            if (hatchIndex >= hatches.size()) {
                finishOutputSelector();
                return false;
            }
            var hatch = hatches.get(hatchIndex);
            int currentHatch = hatchIndex++;
            if (hatch.kind() == HatchKind.ENERGY_OUTPUT && hatch.selector().equals(selector)) {
                found = true;
                long amount = Math.min(remaining, hatch.receivable());
                if (amount > 0) {
                    credits.add(new Allocation(currentHatch, amount));
                    hatches.set(currentHatch, hatch.withCredit(amount));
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
                outputStatus = EnergyOutputTransactions.Status.MISSING_HATCH;
                phase = Phase.DONE;
                return;
            }
            if (remaining > 0) {
                outputStatus = EnergyOutputTransactions.Status.BLOCKED;
                phase = Phase.DONE;
                return;
            }
            selectorIndex++;
            hatchIndex = 0;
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
            if (hatchIndex >= hatches.size()) {
                inputStatus = input.status();
                phase = Phase.DONE;
                return false;
            }
            int currentHatch = hatchIndex++;
            var hatch = hatches.get(currentHatch);
            long amount = input.take(hatch.kind(), hatch.selector(), hatch.extractable());
            if (amount > 0) {
                debits.add(new Allocation(currentHatch, amount));
                hatches.set(currentHatch, hatch.withDebit(amount));
            }
            if (input.status() == InputStatus.READY) {
                selectorIndex++;
                hatchIndex = 0;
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
            hatches.clear();
            energyParts.clear();
            stores.clear();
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
