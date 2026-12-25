package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import net.minecraft.core.HolderLookup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Detached trigger capture, due-row draws and exact allocation in one owner
 * allowance.
 */
final class TriggeredItemTickPlanning extends SampledTickPlan<FrozenRecipeRun> {

    private enum Phase {
        DECLARATIONS,
        OUTPUT_HATCHES,
        OUTPUT_SLOTS,
        RUN,
        INPUT_HATCHES,
        INPUT_SLOTS,
        ROW,
        EMIT,
        OUTPUT_CLAIMS
    }

    private static final class DueRun {

        private final int run;
        private final List<TriggeredResourceData.Row> rows = new ArrayList<>();
        private boolean inputs;

        private DueRun(int run) {
            this.run = run;
        }
    }

    private static final class Source {

        private final DueRun due;
        private final List<InputImage> hatches = new ArrayList<>();
        private final List<TriggeredItemInputPlanning.Supply> supplies = new ArrayList<>();
        private final Set<String> selectors = new HashSet<>();

        private Source(DueRun due) {
            this.due = due;
        }
    }

    private record InputImage(Object address, String part, long revision, int group, String selector, int slots) {

        private static InputImage capture(RecipeHatchSnapshot hatch) {
            return new InputImage(
                    hatch.detachedPhysicalIdentity(),
                    hatch.partId(),
                    hatch.revision(),
                    hatch.inputGroup(),
                    hatch.selector(),
                    hatch.itemSlotCount());
        }
    }

    private static final class BusImage implements ItemOutputLayout.Bus {

        private final Object address;
        private final String part;
        private final long revision;
        private final String selector;
        private final boolean bulk;
        private final List<Integer> limits;
        private final ItemResourceKey[] keys;
        private final long[] amounts;

        private BusImage(RecipeHatchSnapshot hatch) {
            address = hatch.detachedPhysicalIdentity();
            part = hatch.partId();
            revision = hatch.revision();
            selector = hatch.selector();
            bulk = hatch.bulkItems();
            limits = hatch.slotLimits();
            keys = new ItemResourceKey[hatch.itemSlotCount()];
            amounts = new long[keys.length];
        }

        private boolean matchesHeader(RecipeHatchSnapshot hatch) {
            return hatch.kind() == HatchKind.ITEM_OUTPUT && address.equals(hatch.detachedPhysicalIdentity()) && part.equals(hatch.partId()) && revision == hatch.revision() && selector.equals(hatch.selector()) && bulk == hatch.bulkItems() && keys.length == hatch.itemSlotCount() && limits.equals(hatch.slotLimits());
        }

        private boolean matches(RecipeHatchSnapshot hatch) {
            if (!matchesHeader(hatch)) {
                return false;
            }
            for (int slot = 0; slot < keys.length; slot++) {
                if (!Objects.equals(keys[slot], hatch.itemKey(slot)) || amounts[slot] != hatch.itemAmount(slot)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public String part() {
            return part;
        }

        @Override
        public String selector() {
            return selector;
        }

        @Override
        public boolean bulkItems() {
            return bulk;
        }

        @Override
        public int itemSlotCount() {
            return keys.length;
        }

        @Override
        public ItemResourceKey itemKey(int slot) {
            return keys[slot];
        }

        @Override
        public long itemAmount(int slot) {
            return amounts[slot];
        }

        @Override
        public List<Integer> slotLimits() {
            return limits;
        }
    }

    private final HolderLookup.Provider registries;
    private List<DueRun> dueRuns = new ArrayList<>();
    private List<Source> sources = new ArrayList<>();
    private List<BusImage> buses = new ArrayList<>();
    private Set<String> outputSelectors = new HashSet<>();
    private List<TriggeredItemInputPlanning.Demand> demands = new ArrayList<>();
    private Map<ItemResourceKey, Long> totals = new LinkedHashMap<>();
    private List<RecipeCandidate.Output<ItemResourceKey>> claims = new ArrayList<>();
    private Set<ItemResourceKey> outputKeys = new HashSet<>();
    private Iterator<Map.Entry<ItemResourceKey, Long>> outputEntries;
    private TriggeredItemInputPlanning inputs;
    private ItemOutputLayout.Planning outputs;
    private TickRowSampling sampling;
    private Phase phase = Phase.DECLARATIONS;
    private int runIndex;
    private int rowIndex;
    private int hatchIndex;
    private int slotIndex;
    private boolean outputRequired;

    TriggeredItemTickPlanning(RecipeExecutionTicket ticket, List<FrozenRecipeRun> runs) {
        super(ticket, runs);
        registries = ticket.level().registryAccess();
        attach(ticket);
    }

    @Override
    protected void openInputs() {
        if (!demands.isEmpty()) {
            inputs = new TriggeredItemInputPlanning(sources.stream().map(source -> source.supplies).toList(), demands);
            allocate(inputs::advance, inputs::status);
        }
    }

    @Override
    protected void openOutputs() {
        if (!claims.isEmpty()) {
            outputs = new ItemOutputLayout(structureRevision, buses, outputKeys)
                    .plan(RecipeCandidate.outputOnly("triggered_items", claims));
            planOutputs(outputs::advance);
        }
    }

    @Override
    protected void captureStep() {
        switch (phase) {
            case DECLARATIONS -> captureDeclaration();
            case OUTPUT_HATCHES -> captureOutputHatch();
            case OUTPUT_SLOTS -> captureOutputSlot();
            case RUN -> beginRun();
            case INPUT_HATCHES -> captureInputHatch();
            case INPUT_SLOTS -> captureInputSlot();
            case ROW -> beginRow();
            case EMIT -> emitRow();
            case OUTPUT_CLAIMS -> captureOutputClaim();
            default -> throw new IllegalStateException("Unexpected trigger preparation phase");
        }
    }

    private void captureDeclaration() {
        if (runIndex == runs.size()) {
            runIndex = rowIndex = 0;
            if (dueRuns.isEmpty()) {
                status = TickStatus.READY;
            } else {
                phase = outputRequired ? Phase.OUTPUT_HATCHES : Phase.RUN;
            }
            return;
        }
        var run = runs.get(runIndex);
        var rows = run.scheduledTriggers();
        if (rowIndex == rows.size()) {
            runIndex++;
            rowIndex = 0;
            return;
        }
        var row = rows.get(rowIndex++);
        if (!row.resource().equals("item") || !RecipeTriggeredResources.due(run, row)) {
            return;
        }
        if (dueRuns.isEmpty() || dueRuns.getLast().run != runIndex) {
            dueRuns.add(new DueRun(runIndex));
        }
        var due = dueRuns.getLast();
        due.rows.add(row);
        due.inputs |= row.io() == RecipeModifier.Io.INPUT;
        outputRequired |= row.io() == RecipeModifier.Io.OUTPUT;
    }

    private void captureOutputHatch() {
        if (hatchIndex == freshOutputs.hatches().size()) {
            hatchIndex = 0;
            phase = Phase.RUN;
            return;
        }
        var hatch = freshOutputs.hatches().get(hatchIndex);
        if (hatch.kind() != HatchKind.ITEM_OUTPUT) {
            hatchIndex++;
            return;
        }
        outputSelectors.add(hatch.selector());
        buses.add(new BusImage(hatch));
        slotIndex = 0;
        phase = Phase.OUTPUT_SLOTS;
    }

    private void captureOutputSlot() {
        var bus = buses.getLast();
        if (hatchIndex >= freshOutputs.hatches().size() || !bus.matchesHeader(freshOutputs.hatches().get(hatchIndex))) {
            status = TickStatus.STALE;
            return;
        }
        if (slotIndex == bus.itemSlotCount()) {
            hatchIndex++;
            phase = Phase.OUTPUT_HATCHES;
            return;
        }
        var hatch = freshOutputs.hatches().get(hatchIndex);
        bus.keys[slotIndex] = hatch.itemKey(slotIndex);
        bus.amounts[slotIndex] = hatch.itemAmount(slotIndex);
        slotIndex++;
    }

    private void beginRun() {
        if (runIndex == dueRuns.size()) {
            outputEntries = totals.entrySet().iterator();
            phase = Phase.OUTPUT_CLAIMS;
            return;
        }
        var due = dueRuns.get(runIndex);
        var source = sourceFor(runs.get(due.run));
        if (source == null || !runs.get(due.run).matchesInputGroups(source)) {
            status = TickStatus.STALE;
            return;
        }
        sources.add(new Source(due));
        rowIndex = hatchIndex = slotIndex = 0;
        phase = due.inputs ? Phase.INPUT_HATCHES : Phase.ROW;
    }

    private void captureInputHatch() {
        var source = sourceFor(runs.get(dueRuns.get(runIndex).run));
        if (source == null) {
            status = TickStatus.STALE;
            return;
        }
        if (hatchIndex == source.hatches().size()) {
            phase = Phase.ROW;
            return;
        }
        if (hatchIndex >= source.hatches().size()) {
            status = TickStatus.STALE;
            return;
        }
        var hatch = source.hatches().get(hatchIndex);
        if (hatch.kind() != HatchKind.ITEM_INPUT) {
            hatchIndex++;
            return;
        }
        var captured = sources.getLast();
        captured.hatches.add(InputImage.capture(hatch));
        captured.selectors.add(hatch.selector());
        slotIndex = 0;
        phase = Phase.INPUT_SLOTS;
    }

    private static TriggeredItemInputPlanning.Supply supply(RecipeHatchSnapshot hatch, int inputHatch, int slot) {
        return new TriggeredItemInputPlanning.Supply(
                hatch.detachedPhysicalIdentity(),
                hatch.partId(),
                hatch.revision(),
                hatch.inputGroup(),
                hatch.selector(),
                inputHatch,
                slot,
                hatch.itemKey(slot),
                hatch.itemAmount(slot));
    }

    private void captureInputSlot() {
        var source = sourceFor(runs.get(dueRuns.get(runIndex).run));
        if (source == null) {
            status = TickStatus.STALE;
            return;
        }
        if (hatchIndex >= source.hatches().size()) {
            status = TickStatus.STALE;
            return;
        }
        var hatch = source.hatches().get(hatchIndex);
        if (hatch.kind() != HatchKind.ITEM_INPUT || !InputImage.capture(hatch).equals(sources.getLast().hatches.getLast())) {
            status = TickStatus.STALE;
            return;
        }
        if (slotIndex == hatch.itemSlotCount()) {
            hatchIndex++;
            phase = Phase.INPUT_HATCHES;
            return;
        }
        var captured = sources.getLast();
        captured.supplies.add(supply(hatch, captured.hatches.size() - 1, slotIndex++));
    }

    private void beginRow() {
        var due = dueRuns.get(runIndex);
        if (rowIndex == due.rows.size()) {
            runIndex++;
            phase = Phase.RUN;
            return;
        }
        var row = due.rows.get(rowIndex);
        var selectors = row.io() == RecipeModifier.Io.INPUT ? sources.getLast().selectors : outputSelectors;
        if (!selectors.contains(row.selector())) {
            status = row.io() == RecipeModifier.Io.INPUT ? TickStatus.MISSING_INPUT : TickStatus.MISSING_OUTPUT;
            return;
        }
        var run = runs.get(due.run);
        sampling = TickRowSampling.triggeredItem(run, row, rowIndex);
        sample(sampling::advance, sampling::complete);
        phase = Phase.EMIT;
    }

    private void emitRow() {
        var row = dueRuns.get(runIndex).rows.get(rowIndex++);
        long actual = sampling.amount();
        sampling.close();
        sampling = null;
        var key = ItemResourceKey.of(row.item().orElseThrow(), registries).withSelector(row.selector());
        if (row.io() == RecipeModifier.Io.INPUT) {
            demands.add(
                    new TriggeredItemInputPlanning.Demand(
                            sources.size() - 1,
                            row.match().equals("item") ? key.ignoringComponents() : key,
                            row.amount(),
                            actual));
        } else if (actual > 0) {
            totals.merge(key, actual, Math::addExact);
        }
        phase = Phase.ROW;
    }

    private void captureOutputClaim() {
        if (!outputEntries.hasNext()) {
            outputEntries = null;
            totals = Map.of();
            beginAllocation();
            return;
        }
        var entry = outputEntries.next();
        claims.add(new RecipeCandidate.Output<>(entry.getKey(), entry.getValue()));
        outputKeys.add(entry.getKey());
    }

    @Override
    protected TickResult bindResult() {
        var ticket = freshInputs;
        var proofs = new ArrayList<RecipeExecutionTicket>();
        var sourceHatches = new ArrayList<List<RecipeHatchSnapshot>>();
        for (var captured : sources) {
            var run = runs.get(captured.due.run);
            var proof = ticket.forRun(run).orElse(null);
            if (proof == null || !run.matchesInputGroups(proof)) {
                return stale();
            }
            proofs.add(proof);
            if (!captured.due.inputs) {
                sourceHatches.add(List.of());
                continue;
            }
            var hatches = proof.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.ITEM_INPUT).toList();
            if (hatches.size() != captured.hatches.size()) {
                return stale();
            }
            int supply = 0;
            for (int hatchIndex = 0; hatchIndex < hatches.size(); hatchIndex++) {
                var hatch = hatches.get(hatchIndex);
                if (!InputImage.capture(hatch).equals(captured.hatches.get(hatchIndex))) {
                    return stale();
                }
                for (int slot = 0; slot < hatch.itemSlotCount(); slot++) {
                    if (supply == captured.supplies.size() || !supply(hatch, hatchIndex, slot).equals(captured.supplies.get(supply++))) {
                        return stale();
                    }
                }
            }
            if (supply != captured.supplies.size()) {
                return stale();
            }
            sourceHatches.add(hatches);
        }
        if (outputRequired) {
            int index = 0;
            for (var hatch : ticket.hatches()) {
                if (hatch.kind() == HatchKind.ITEM_OUTPUT && (index == buses.size() || !buses.get(index++).matches(hatch))) {
                    return stale();
                }
            }
            if (index != buses.size()) {
                return stale();
            }
        }
        // FailurePolicy can re-enter with no remaining work. A completed shortage
        // remains authoritative only while this entire fresh physical image agrees.
        if (status != TickStatus.READY) {
            return TickResult.failed(status);
        }
        var debits = inputs == null ? List.<TriggeredItemExecution.Debit>of() : inputs.debits().stream()
                .map(
                        debit -> new TriggeredItemExecution.Debit(
                                sourceHatches.get(debit.source()).get(debit.hatch()),
                                debit.slot(),
                                debit.amount()))
                .toList();
        return TickResult.ready(TriggeredItemExecution.bind(ticket, proofs, debits, outputs));
    }

    @Override
    public void close() {
        super.close();
        if (sampling != null) {
            sampling.close();
            sampling = null;
        }
        if (inputs != null) {
            inputs.close();
            inputs = null;
        }
        dueRuns = List.of();
        sources = List.of();
        buses = List.of();
        outputSelectors = Set.of();
        demands = List.of();
        totals = Map.of();
        claims = List.of();
        outputKeys = Set.of();
        outputEntries = null;
        outputs = null;
    }
}
