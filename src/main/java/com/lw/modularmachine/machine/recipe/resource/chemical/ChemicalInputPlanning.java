package com.lw.modularmachine.machine.recipe.resource.chemical;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.ChemicalRecipeSampling;
import com.lw.modularmachine.machine.recipe.execution.ChemicalTransactions;
import com.lw.modularmachine.machine.recipe.execution.PatternInputTransaction;
import com.lw.modularmachine.machine.recipe.execution.RecipeCommitGuard;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeHatchSnapshot;
import com.lw.modularmachine.machine.recipe.execution.TickInputAllocation;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Startup full proof and frozen sampled debits share the enclosing preparation
 * budget. Only detached quantities and weak physical addresses enter the
 * cursor; the original ticket fences fresh binding without authorizing an old
 * write.
 */
final class ChemicalInputPlanning implements RecipeResourceExecution.Preparation {

    private enum Phase {
        HATCHES,
        INPUT,
        ROWS,
        SAMPLE,
        SAMPLED_TOTALS,
        DEMANDS,
        ALLOCATION
    }

    private RecipeExecutionTicket origin;
    private TickInputAllocation<ResourceLocation> allocation;
    private List<RecipeResourceExecution.Input<ChemicalRecipeData>> inputs;
    private List<TickInputAllocation.Supply<ResourceLocation>> supplies = new ArrayList<>();
    private List<TickInputAllocation.Demand<ResourceLocation>> demands = new ArrayList<>();
    private Set<String> selectors = new HashSet<>();
    private List<ChemicalRequirement> rows = new ArrayList<>();
    private Map<ChemicalResourceKey, Long> fullTotals = new LinkedHashMap<>();
    private Map<ChemicalResourceKey, Long> sampledTotals = new LinkedHashMap<>();
    private Iterator<Map.Entry<ChemicalResourceKey, Long>> demandEntries;
    private ChemicalRecipeSampling.Cursor sampling;
    private Phase phase = Phase.HATCHES;
    private Status status = Status.PENDING;
    private int hatchIndex;
    private int inputIndex;
    private int rowIndex;
    private int sampledIndex;

    ChemicalInputPlanning(RecipeExecutionTicket ticket, List<RecipeResourceExecution.Input<ChemicalRecipeData>> inputs) {
        ticket.requireServerThread();
        origin = ticket;
        // The registry owns an immutable input declaration list. Capturing its rows
        // and the ticket's detached hatches starts only after nonzero owner work.
        this.inputs = inputs;
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int workBudget) {
        if (origin == null) {
            throw new IllegalStateException("Closed Chemical startup planning");
        }
        origin.requireServerThread();
        if (workBudget < 0) {
            throw new IllegalArgumentException("Negative Chemical startup work budget");
        }
        if (status != Status.PENDING) {
            return new Progress(status, 0);
        }
        try {
            int used = 0;
            while (status == Status.PENDING && used < workBudget) {
                if (phase == Phase.ALLOCATION) {
                    used += allocation.advance(workBudget - used);
                    status = convert(allocation.status());
                } else if (phase == Phase.SAMPLE) {
                    used += sampling.advance(workBudget - used);
                    if (sampling.complete()) {
                        phase = Phase.SAMPLED_TOTALS;
                    }
                } else {
                    used++;
                    switch (phase) {
                        case HATCHES -> captureHatch();
                        case INPUT -> beginInput();
                        case ROWS -> captureRow();
                        case SAMPLED_TOTALS -> captureSampledRow();
                        case DEMANDS -> captureDemand();
                        default -> throw new IllegalStateException("Invalid Chemical capture phase");
                    }
                }
            }

            return new Progress(status, used);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void captureHatch() {
        if (hatchIndex == origin.hatches().size()) {
            phase = Phase.INPUT;
            return;
        }
        var hatch = origin.hatches().get(hatchIndex++);
        if (hatch.kind() == HatchKind.CHEMICAL_INPUT) {
            selectors.add(hatch.selector());
            supplies.add(capture(hatch));
        }
    }

    private void beginInput() {
        if (inputIndex == inputs.size()) {
            allocation = new TickInputAllocation<>(
                    origin.structureRevision(),
                    origin.definitionEpoch(),
                    List.of(),
                    List.of(supplies),
                    demands);
            supplies = List.of();
            inputs = List.of();
            selectors = Set.of();
            status = convert(allocation.status());
            phase = Phase.ALLOCATION;
            return;
        }
        var input = inputs.get(inputIndex);
        if (input.ticket() != origin && !input.ticket().canBindPreparation(origin)) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        rowIndex = sampledIndex = 0;
        rows = new ArrayList<>();
        fullTotals = new LinkedHashMap<>();
        sampledTotals = new LinkedHashMap<>();
        phase = Phase.ROWS;
    }

    private void captureRow() {
        var input = inputs.get(inputIndex);
        if (rowIndex == input.data().inputs().size()) {
            if (input.run().isPresent()) {
                var run = input.run().orElseThrow();
                sampling = new ChemicalRecipeSampling.Cursor(
                        rows,
                        run.randomSeed(),
                        run.parallelInstances(),
                        RecipeModifier.Io.INPUT,
                        -1);
                phase = Phase.SAMPLE;
            } else {
                demandEntries = fullTotals.entrySet().iterator();
                phase = Phase.DEMANDS;
            }
            return;
        }
        var row = input.data().inputs().get(rowIndex++).scaled(input.instances());
        rows.add(row);
        var key = new ChemicalResourceKey(row.chemical(), row.selector());
        fullTotals.merge(key, row.amount(), Math::addExact);
        if (input.run().isEmpty()) {
            // Unpaid admission proves full quantities, including chance-zero rows.
            sampledTotals.merge(key, row.amount(), Math::addExact);
        }
    }

    private void captureSampledRow() {
        var sampled = sampling.result();
        if (sampledIndex == sampled.size()) {
            sampling.close();
            sampling = null;
            demandEntries = fullTotals.entrySet().iterator();
            phase = Phase.DEMANDS;
            return;
        }
        var row = sampled.get(sampledIndex++);
        sampledTotals.merge(new ChemicalResourceKey(row.chemical(), row.selector()), row.amount(), Math::addExact);
    }

    private void captureDemand() {
        if (!demandEntries.hasNext()) {
            demandEntries = null;
            fullTotals = Map.of();
            sampledTotals = Map.of();
            rows = List.of();
            inputIndex++;
            phase = Phase.INPUT;
            return;
        }
        var entry = demandEntries.next();
        var key = entry.getKey();
        if (!selectors.contains(key.selector())) {
            status = Status.REJECTED;
            return;
        }
        demands.add(
                new TickInputAllocation.Demand<>(
                        0,
                        key.selector(),
                        key.chemical(),
                        entry.getValue(),
                        sampledTotals.getOrDefault(key, 0L)));
    }

    @Override
    public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
        if (origin == null || status != Status.READY || !origin.canRebindPreparation(ticket)) {
            return null;
        }
        var hatches = inputHatches(ticket);
        if (!allocation
                .canBind(ticket.structureRevision(), ticket.definitionEpoch(), List.of(), List.of(capture(hatches)), demands)) {
            return null;
        }
        var debits = allocation.debits().stream()
                .map(debit -> new ChemicalTransactions.InputDebit(hatches.get(debit.hatch()), debit.amount())).toList();
        var batch = ChemicalTransactions.inputsSelected(debits);
        if (batch == null) {
            return null;
        }
        // The enclosing sequence closes this plan after witness transfer. The
        // participant keeps its own proof and batch until the transaction resolves.
        var source = origin;

        return new PreparedRecipeResource.HatchBatch() {

            @Override
            public boolean current() {
                return source.canRebindPreparation(ticket) && RecipeCommitGuard.validate(ticket);
            }

            @Override
            public void addPatterns(PatternInputTransaction patterns) {
                batch.addPatterns(patterns);
            }

            @Override
            public void reserveHatches() {
                batch.reserveHatches();
            }

            @Override
            public void writeHatches() {
                batch.writeHatches();
            }

            @Override
            public void resolve(boolean commit) {
                batch.resolve(commit);
            }

            @Override
            public void publish() {
                batch.publish();
            }
        };
    }

    @Override
    public void close() {
        if (allocation != null) {
            allocation.close();
            allocation = null;
        }
        if (sampling != null) {
            sampling.close();
            sampling = null;
        }
        origin = null;
        inputs = List.of();
        supplies = List.of();
        demands = List.of();
        rows = List.of();
        selectors = Set.of();
        fullTotals = Map.of();
        sampledTotals = Map.of();
        demandEntries = null;
        status = Status.REJECTED;
    }

    private static List<RecipeHatchSnapshot> inputHatches(RecipeExecutionTicket ticket) {
        return ticket.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.CHEMICAL_INPUT).toList();
    }

    private static List<TickInputAllocation.Supply<ResourceLocation>> capture(List<RecipeHatchSnapshot> hatches) {
        return hatches.stream().map(ChemicalInputPlanning::capture).toList();
    }

    private static TickInputAllocation.Supply<ResourceLocation> capture(RecipeHatchSnapshot hatch) {
        return new TickInputAllocation.Supply<>(
                hatch.detachedPhysicalIdentity(),
                hatch.partId(),
                hatch.revision(),
                hatch.inputGroup(),
                hatch.selector(),
                hatch.chemical().isEmpty() ? null : hatch.chemical().chemical(),
                hatch.chemical().amount());
    }

    private static Status convert(TickInputAllocation.Status value) {
        return switch (value) {
            case PENDING -> Status.PENDING;
            case READY -> Status.READY;
            case INSUFFICIENT -> Status.REJECTED;
            case STALE -> throw new UpgradeRecipeCheckHandlers.StaleException();
        };
    }
}
