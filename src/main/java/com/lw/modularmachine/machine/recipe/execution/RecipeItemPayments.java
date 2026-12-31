package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.allocation.ToolCapacityAllocation;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Internal server-thread tool proofs and detached startup replacements. Full
 * ordinary demands reserve their slices before tool payment, even for
 * probability zero. The caller owns final revalidation and inventory leases;
 * item hooks must finish before those leases are acquired.
 */
public final class RecipeItemPayments {

    private static final long TOOL_SEED = 0x544F4F4C00000000L;

    /**
     * The bounded joint proof could not prove feasibility or infeasibility. Callers
     * must surface this as an unsupported check, never as NO_MATCH.
     */
    public static final class InconclusiveAllocationException extends IllegalStateException {

        private static final long serialVersionUID = 1L;

        public enum Kind {
            TOOL
        }

        private final Kind kind;
        private final RecipeExecutionTicket origin;
        private final boolean retainable;
        private final String recipeId;

        private InconclusiveAllocationException(Kind kind, RecipeExecutionTicket origin, MachineRecipe recipe, RecipeCandidate<ItemResourceKey> candidate, boolean fixedDemand) {
            super(
                    "Joint item allocation exceeded its bounded " + kind + " proof budget; recipe=" + (candidate == null ? "direct" : candidate
                            .id()));
            this.kind = kind;
            this.origin = origin;
            recipeId = candidate == null ? null : candidate.id();
            retainable = fixedDemand && recipe.ingredientArrays().inputs().isEmpty() && recipe.scriptOptions().itemCallbacks().stream()
                    .noneMatch(binding -> binding.io() == RecipeModifier.Io.INPUT && !binding.modifiers().isEmpty()) &&
                    recipe.resourceData().entries().stream().noneMatch(
                            entry -> (entry.hasInputs() || entry.hasOutputs()) && entry.type() != RecipeResourceDefinitions.ITEM && entry.type() != RecipeResourceDefinitions.FLUID && entry.type() != RecipeResourceDefinitions.CHEMICAL && entry.type() != RecipeResourceDefinitions.ENERGY);
        }

        public Kind kind() {
            return kind;
        }

        public boolean retainable() {
            return retainable;
        }

        public Optional<String> recipeId() {
            return Optional.ofNullable(recipeId);
        }

        public boolean belongsTo(RecipeExecutionTicket searchTicket) {
            return origin.owner() == searchTicket.owner() && origin.generation() == searchTicket.generation() && origin.definitionEpoch() == searchTicket.definitionEpoch() && origin.structureRevision() == searchTicket.structureRevision();
        }

        /**
         * A search owns this cursor; the retained ticket carries no inventory lease.
         */
        public InputRecheck beginRecheck() {
            return new InputRecheck(this);
        }
    }

    public record RecheckResult(
                                boolean complete,
                                int workUsed,
                                Optional<RecipeExecutionTicket.Invalidation> invalidation) {

        public RecheckResult {
            Objects.requireNonNull(invalidation, "invalidation");
            if (workUsed < 0 || !complete && invalidation.isPresent()) {
                throw new IllegalArgumentException("Invalid failed item-proof recheck result");
            }
        }
    }

    /**
     * Rechecks a fixed-demand proof's captured resource dependencies under the
     * search owner's remaining budget. FE stock, new snapshots and payment are
     * excluded; candidate input/output changes permit a fresh search.
     */
    public static final class InputRecheck {

        private final InconclusiveAllocationException failure;
        private final RecipeExecutionTicket origin;
        private int hatchIndex;
        private int slotIndex;

        private InputRecheck(InconclusiveAllocationException failure) {
            this.failure = failure;
            origin = failure.origin;
        }

        public InconclusiveAllocationException failure() {
            return failure;
        }

        public RecheckResult advance(int budget, long deadline) {
            origin.requireServerThread();
            if (budget < 0) {
                throw new IllegalArgumentException("Negative failed item-proof recheck budget");
            }
            if (!origin.searchContextCurrent()) {
                return finish(0, contextInvalidation());
            }
            int used = 0;
            var hatches = origin.hatches();
            while (hatchIndex < hatches.size() && used < budget && (deadline == Long.MAX_VALUE || System.nanoTime() - deadline < 0)) {
                var hatch = hatches.get(hatchIndex);
                used++;
                boolean current;
                if (hatch.patternInput()) {
                    current = hatch.sameLiveStamp(origin.level());
                } else if (hatch.kind().resource() == ResourceType.ITEM) {
                    current = hatch.itemInputSlotCurrent(origin.level(), slotIndex);
                } else {
                    current = hatch.matchesPreparation(origin.level());
                }
                if (!current) {
                    long actual = hatch.patternInput() ? -1 : hatch.resources().resourceRevision();
                    return finish(
                            used,
                            Optional.of(
                                    new RecipeExecutionTicket.Invalidation(
                                            RecipeExecutionTicket.Fence.HATCH_CONTENTS,
                                            hatch.partId(),
                                            hatch.revision(),
                                            actual)));
                }
                if (hatch.patternInput() || hatch.kind().resource() != ResourceType.ITEM || ++slotIndex >= Math.max(1, hatch.itemSlotCount())) {
                    hatchIndex++;
                    slotIndex = 0;
                }
            }
            if (!origin.searchContextCurrent()) {
                return finish(used, contextInvalidation());
            }
            if (hatchIndex == hatches.size()) {
                return finish(used, Optional.empty());
            }
            return new RecheckResult(false, used, Optional.empty());
        }

        private Optional<RecipeExecutionTicket.Invalidation> contextInvalidation() {
            return Optional.of(
                    origin.searchContextInvalidation().orElseGet(
                            () -> new RecipeExecutionTicket.Invalidation(RecipeExecutionTicket.Fence.STRUCTURE, "", -1, -1)));
        }

        private RecheckResult finish(int workUsed, Optional<RecipeExecutionTicket.Invalidation> invalidation) {
            hatchIndex = 0;
            slotIndex = 0;
            return new RecheckResult(true, workUsed, invalidation);
        }
    }

    private RecipeItemPayments() {}

    private record PhysicalSlot(Object storage, int slot) {

        @Override
        public boolean equals(Object other) {
            return other instanceof PhysicalSlot value && Objects.equals(storage, value.storage) && slot == value.slot;
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hashCode(storage) + slot;
        }
    }

    /**
     * Per-invocation maximum-demand ledger. Its detached remaining balance is
     * independent of the sampled replacements installed in the caller's map.
     */
    private static final class Slot {

        private final RecipeHatchSnapshot hatch;
        private final int index;
        private final ItemStack initialProof;
        private ItemStack remainingProof;

        private Slot(RecipeHatchSnapshot hatch, int index, ItemStack remainingProof) {
            this.hatch = hatch;
            this.index = index;
            initialProof = remainingProof.copy();
            this.remainingProof = remainingProof;
        }
    }

    /**
     * Budgeted joint proof. Special payments reserve capacity first, then the
     * ordinary input cursor allocates only the remaining count in each physical
     * slot.
     */
    public static final class AllocationCursor {

        private enum Stage {
            INPUT_ROWS,
            INPUT_MEMBERS,
            TOOL_ROWS,
            CAPTURE,
            TOOL_SUPPLIES,
            TOOL_DEMANDS,
            TOOLS,
            RESET_TOOL_ROWS,
            TOOL_WITNESS,
            CAPACITIES,
            ORDINARY,
            FREEZE_TOOLS,
            PUBLISH,
            COMPLETE
        }

        private final RecipeExecutionTicket ticket;
        private final MachineRecipe recipe;
        private final RecipeCandidate<ItemResourceKey> candidate;
        private final Batch batch;
        private final RecipeItemInputAllocation.MatchingSlots matchingSlots;
        private final boolean fixedDemand;
        private final Map<String, Set<Item>> inputTypes = new HashMap<>();
        private final List<Slot> slots = new ArrayList<>();
        private List<List<ToolOperation>> plannedTools = new ArrayList<>();
        private final Set<PhysicalSlot> seen = new HashSet<>();
        private Map<RecipeItemInputAllocation.PhysicalSlot, Long> capacities = new HashMap<>();
        private Stage stage = Stage.INPUT_ROWS;
        private int inputRowIndex;
        private int inputMemberIndex;
        private List<ItemStack> inputMembers = List.of();
        private int setupIndex;
        private ToolCapacityAllocation.Supply[] toolSupplies;
        private ToolCapacityAllocation.Demand[] toolDemands;
        private int hatchIndex;
        private int slotIndex;
        private int toolWitnessIndex;
        private int capacityIndex;
        private RecipeItemInputAllocation.Cursor ordinary;
        private RecipeItemInputAllocation pendingAllocation;
        private RecipeItemInputAllocation result;
        private List<List<ToolOperation>> frozenTools;
        private List<ToolOperation> frozenToolRow;
        private int freezeRow;
        private int freezeOperation;
        private boolean closed;
        private ToolCapacityAllocation toolAllocation;
        private InconclusiveAllocationException inconclusive;

        private AllocationCursor(RecipeExecutionTicket ticket, MachineRecipe recipe, RecipeCandidate<ItemResourceKey> candidate, Batch batch, RecipeItemInputAllocation.MatchingSlots matchingSlots, boolean fixedDemand) {
            this.ticket = ticket;
            this.recipe = recipe;
            this.candidate = candidate;
            this.batch = batch;
            this.matchingSlots = matchingSlots;
            this.fixedDemand = fixedDemand;
            // Candidate-only catalogs declare ordinary inputs without native tool payments.
            if (recipe == null) {
                Objects.requireNonNull(candidate, "candidate");
            }
            if (recipe == null || recipe.itemPayments().isEmpty()) {
                stage = Stage.ORDINARY;
            }
        }

        public boolean complete() {
            return stage == Stage.COMPLETE;
        }

        public Optional<RecipeItemInputAllocation> allocation() {
            if (!complete()) {
                throw new IllegalStateException("Joint item allocation is still in progress");
            }
            return Optional.ofNullable(result);
        }

        public int advance(int budget) {
            ticket.requireServerThread();
            if (closed && !complete()) {
                throw new IllegalStateException("Joint item allocation is closed");
            }
            if (budget < 0) {
                throw new IllegalArgumentException("Negative joint item allocation budget");
            }
            if (budget > 0 && inconclusive != null) {
                throw inconclusive;
            }
            int used = 0;
            while (!complete() && used < budget) {
                try {
                    switch (stage) {
                        case INPUT_ROWS -> {
                            used++;
                            prepareInputRow();
                        }
                        case INPUT_MEMBERS -> {
                            used++;
                            prepareInputMember();
                        }
                        case TOOL_ROWS -> {
                            used++;
                            if (setupIndex < recipe.itemPayments().tools().size()) {
                                plannedTools.add(new ArrayList<>());
                                setupIndex++;
                            } else {
                                setupIndex = 0;
                                stage = Stage.CAPTURE;
                            }
                        }
                        case CAPTURE -> {
                            used++;
                            captureNextSlot();
                        }
                        case TOOL_SUPPLIES -> {
                            used++;
                            prepareToolSupply();
                        }
                        case TOOL_DEMANDS -> {
                            used++;
                            prepareToolDemand();
                        }
                        case TOOLS -> {
                            if (toolAllocation == null) {
                                toolAllocation = beginToolAllocation();
                            }
                            int work = toolAllocation.advance(budget - used);
                            used += work;
                            if (!toolAllocation.complete()) {
                                if (work == 0) {
                                    return used;
                                }
                                continue;
                            }
                            if (toolAllocation.inconclusive()) {
                                inconclusive = new InconclusiveAllocationException(
                                        InconclusiveAllocationException.Kind.TOOL,
                                        ticket,
                                        recipe,
                                        candidate,
                                        fixedDemand);
                                throw inconclusive;
                            }
                            if (!toolAllocation.feasible()) {
                                fail();
                                continue;
                            }
                            beginToolWitness();
                        }
                        case RESET_TOOL_ROWS -> {
                            used++;
                            if (setupIndex < plannedTools.size()) {
                                plannedTools.set(setupIndex++, new ArrayList<>());
                            } else {
                                setupIndex = 0;
                                stage = Stage.TOOL_WITNESS;
                            }
                        }
                        case TOOL_WITNESS -> {
                            used++;
                            applyNextToolOperation();
                        }
                        case CAPACITIES -> {
                            used++;
                            buildCapacity();
                        }
                        case ORDINARY -> {
                            if (ordinary == null) {
                                ordinary = candidate == null ? RecipeItemInputAllocation.beginWithCapacities(
                                        recipe,
                                        ticket,
                                        batch.instances(),
                                        batch.mode() == ParallelMode.AGGREGATED,
                                        capacities) :
                                        RecipeItemInputAllocation.beginJointSelected(
                                                candidate,
                                                recipe,
                                                ticket,
                                                batch.instances(),
                                                batch.mode() == ParallelMode.AGGREGATED,
                                                matchingSlots,
                                                capacities);
                            }
                            int work = ordinary.advance(budget - used);
                            used += work;
                            if (work == 0 && !ordinary.complete()) {
                                return used;
                            }
                            if (ordinary.complete()) {
                                var allocation = ordinary.allocation();
                                if (allocation.isPresent()) {
                                    pendingAllocation = allocation.orElseThrow();
                                    frozenTools = new ArrayList<>();
                                    frozenToolRow = new ArrayList<>();
                                    stage = Stage.FREEZE_TOOLS;
                                } else {
                                    rejectToolWitness();
                                }
                            }
                        }
                        case FREEZE_TOOLS -> {
                            used++;
                            freezeNextToolOperation();
                        }
                        case PUBLISH -> {
                            used++;
                            var witness = new PaymentWitness(Collections.unmodifiableList(frozenTools));
                            result = pendingAllocation.withPaymentWitness(witness);
                            stage = Stage.COMPLETE;
                        }
                        case COMPLETE -> throw new IllegalStateException("Completed joint item allocation");
                    }
                } catch (ArithmeticException overflow) {
                    fail();
                }
            }
            if (complete()) {
                close();
            }
            return used;
        }

        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            inputMembers = List.of();
            toolSupplies = null;
            toolDemands = null;
            if (ordinary != null) {
                ordinary.close();
            }
            if (toolAllocation != null) {
                toolAllocation.close();
            }
            pendingAllocation = null;
            plannedTools = List.of();
            frozenTools = null;
            frozenToolRow = null;
        }

        private void freezeNextToolOperation() {
            if (freezeRow == plannedTools.size()) {
                stage = Stage.PUBLISH;
                return;
            }
            var operations = plannedTools.get(freezeRow);
            if (freezeOperation < operations.size()) {
                frozenToolRow.add(operations.get(freezeOperation++));
            } else {
                frozenTools.add(Collections.unmodifiableList(frozenToolRow));
                frozenToolRow = new ArrayList<>();
                freezeRow++;
                freezeOperation = 0;
            }
        }

        private void prepareInputRow() {
            if (inputRowIndex == recipe.inputs().size()) {
                stage = Stage.TOOL_ROWS;
                return;
            }
            var input = recipe.inputs().get(inputRowIndex);
            inputMembers = input.matcher().map(ItemInputMatcher::candidates)
                    .orElseGet(() -> List.of(input.ingredientStack()));
            inputMemberIndex = 0;
            stage = Stage.INPUT_MEMBERS;
        }

        private void prepareInputMember() {
            if (inputMemberIndex == inputMembers.size()) {
                inputMembers = List.of();
                inputRowIndex++;
                stage = Stage.INPUT_ROWS;
                return;
            }
            var input = recipe.inputs().get(inputRowIndex);
            inputTypes.computeIfAbsent(input.selector(), ignored -> new HashSet<>())
                    .add(inputMembers.get(inputMemberIndex++).getItem());
        }

        private void captureNextSlot() {
            if (hatchIndex == ticket.hatches().size()) {
                toolSupplies = new ToolCapacityAllocation.Supply[slots.size()];
                toolDemands = new ToolCapacityAllocation.Demand[recipe.itemPayments().tools().size()];
                setupIndex = 0;
                stage = Stage.TOOL_SUPPLIES;
                return;
            }
            var hatch = ticket.hatches().get(hatchIndex);
            if (hatch.kind() != HatchKind.ITEM_INPUT || slotIndex == hatch.itemSlotCount()) {
                hatchIndex++;
                slotIndex = 0;
                return;
            }
            int index = slotIndex++;
            var identity = hatch.physicalIdentity();
            var key = hatch.itemKey(index);
            if (key != null && hatch.itemAmount(index) > 0 && seen.add(new PhysicalSlot(identity, index)) && inputTypes.getOrDefault(hatch.selector(), Set.of()).contains(hatch.copyItem(index).getItem())) {
                slots.add(new Slot(hatch, index, hatch.copyItem(index)));
            }
        }

        private void prepareToolSupply() {
            if (setupIndex < slots.size()) {
                var stack = slots.get(setupIndex).initialProof;
                toolSupplies[setupIndex++] = stack.isDamageableItem() ? new ToolCapacityAllocation.Supply(
                        stack.getCount(),
                        stack.getMaxDamage(),
                        stack.getDamageValue()) : new ToolCapacityAllocation.Supply(1, 1, 0);
            } else {
                setupIndex = 0;
                stage = Stage.TOOL_DEMANDS;
            }
        }

        private void prepareToolDemand() {
            var tools = recipe.itemPayments().tools();
            if (setupIndex < tools.size()) {
                var tool = tools.get(setupIndex);
                var input = recipe.inputs().get(tool.row());
                toolDemands[setupIndex++] = new ToolCapacityAllocation.Demand(
                        batch.quantity(input.amount(), input.parallelUnaffected()),
                        tool.durability());
            } else {
                setupIndex = 0;
                stage = Stage.TOOLS;
            }
        }

        private ToolCapacityAllocation beginToolAllocation() {
            var supplies = toolSupplies;
            var demands = toolDemands;
            toolSupplies = null;
            toolDemands = null;
            var tools = recipe.itemPayments().tools();
            return new ToolCapacityAllocation(supplies, demands, (row, supply) -> {
                var tool = tools.get(row);
                var input = recipe.inputs().get(tool.row());
                var slot = slots.get(supply);
                return !slot.hatch.patternInput() && slot.hatch.selector().equals(input.selector()) && toolMatches(input, slot.initialProof);
            });
        }

        private void applyNextToolOperation() {
            if (toolWitnessIndex < toolAllocation.operationCount()) {
                var operation = toolAllocation.operation(toolWitnessIndex++);
                var slot = slots.get(operation.supply());
                var toolOperation = new ToolOperation(slot, operation.amount(), operation.durability());
                plannedTools.get(operation.row()).add(toolOperation);
            } else {
                stage = Stage.CAPACITIES;
            }
        }

        private void discardOrdinary() {
            capacities = new HashMap<>();
            capacityIndex = 0;
            if (ordinary != null) {
                ordinary.close();
                ordinary = null;
            }
        }

        private void beginToolWitness() {
            discardOrdinary();
            setupIndex = 0;
            toolWitnessIndex = 0;
            stage = Stage.RESET_TOOL_ROWS;
        }

        private void rejectToolWitness() {
            if (toolAllocation == null) {
                // Ordinary-only probes have no special witness to retry.
                fail();
                return;
            }
            toolAllocation.rejectSolution();
            discardOrdinary();
            stage = Stage.TOOLS;
        }

        private void buildCapacity() {
            if (capacityIndex == slots.size()) {
                stage = Stage.ORDINARY;
                return;
            }
            int index = capacityIndex++;
            var slot = slots.get(index);
            int requiredTools = toolAllocation.reservedItems(index);
            long initialItems = slot.hatch.patternInput() ? slot.hatch.itemAmount(slot.index) : slot.initialProof.getCount();
            long available = ordinaryCapacity(initialItems, requiredTools);
            capacities.put(new RecipeItemInputAllocation.PhysicalSlot(slot.hatch.physicalIdentity(), slot.index), available);
        }

        private void fail() {
            result = null;
            stage = Stage.COMPLETE;
        }
    }

    public static AllocationCursor beginAllocation(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate) {
        return new AllocationCursor(
                ticket,
                recipe,
                null,
                new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
                null,
                false);
    }

    public static AllocationCursor beginSelectedAllocation(RecipeExecutionTicket ticket, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe recipe, RecipeItemInputAllocation.MatchingSlots matchingSlots) {
        return new AllocationCursor(
                ticket,
                recipe,
                candidate,
                new Batch(1, ParallelMode.INDEPENDENT_RUNS),
                matchingSlots,
                true);
    }

    static AllocationCursor beginBatchAllocation(RecipeExecutionTicket ticket, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe recipe, int instances, boolean aggregate, RecipeItemInputAllocation selected) {
        return new AllocationCursor(
                ticket,
                recipe,
                candidate,
                new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
                selected == null ? null : selected.matchingSlots(),
                false);
    }

    private static Optional<RecipeItemInputAllocation> jointAllocation(RecipeExecutionTicket ticket, MachineRecipe recipe, Batch batch) {
        var cursor = new AllocationCursor(ticket, recipe, null, batch, null, false);
        try {
            while (!cursor.complete()) {
                int used = cursor.advance(Integer.MAX_VALUE);
                if (used == 0 && !cursor.complete()) {
                    throw new IllegalStateException(
                            "Synchronous item allocation cannot wait for solver memory; use a resumable cursor");
                }
            }
            return cursor.allocation();
        } finally {
            cursor.close();
        }
    }

    private enum ParallelMode {
        AGGREGATED,
        INDEPENDENT_RUNS
    }

    private record Batch(int instances, ParallelMode mode) {

        int attempts(boolean parallelUnaffected) {
            return mode == ParallelMode.AGGREGATED && parallelUnaffected ? 1 : instances;
        }

        long quantity(long amount, boolean parallelUnaffected) {
            return Math.multiplyExact(amount, attempts(parallelUnaffected));
        }
    }

    private record DebitTarget(long seed, Map<String, NonNullList<ItemStack>> replacements) {}

    private record ToolOperation(Slot slot, long amount, int durability) {}

    /**
     * Immutable completed lists, owned exclusively by the allocation freeze stages.
     */
    static final class PaymentWitness {

        private final List<List<ToolOperation>> tools;

        private PaymentWitness(List<List<ToolOperation>> tools) {
            this.tools = tools;
        }

        List<List<ToolOperation>> tools() {
            return tools;
        }
    }

    public static boolean available(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate) {
        return recipe == null || recipe.itemPayments().isEmpty() || jointAllocation(
                ticket,
                recipe,
                new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS)).isPresent();
    }

    /**
     * Synchronous compatibility helper for direct callers; production starters pass
     * their prepared allocation.
     */
    static boolean apply(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate, long seed, Map<String, NonNullList<ItemStack>> replacements) {
        return recipe.inputs().isEmpty() && recipe.itemPayments().isEmpty() || prepare(
                ticket,
                recipe,
                new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
                Optional.of(new DebitTarget(seed, replacements)),
                null).isPresent();
    }

    static boolean apply(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate, long seed, Map<String, NonNullList<ItemStack>> replacements, RecipeItemInputAllocation allocation) {
        return recipe.inputs().isEmpty() && recipe.itemPayments().isEmpty() || prepare(
                ticket,
                recipe,
                new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
                Optional.of(new DebitTarget(seed, replacements)),
                allocation).isPresent();
    }

    public static Optional<List<RecipeItemCallbackService.InputItem>> toolSlices(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate) {
        return prepare(
                ticket,
                recipe,
                new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
                Optional.empty(),
                null);
    }

    static Optional<List<RecipeItemCallbackService.InputItem>> toolSlices(RecipeExecutionTicket ticket, MachineRecipe recipe, int instances, boolean aggregate, RecipeItemInputAllocation allocation) {
        return prepare(
                ticket,
                recipe,
                new Batch(instances, aggregate ? ParallelMode.AGGREGATED : ParallelMode.INDEPENDENT_RUNS),
                Optional.empty(),
                allocation);
    }

    private static Optional<List<RecipeItemCallbackService.InputItem>> prepare(RecipeExecutionTicket ticket, MachineRecipe recipe, Batch batch, Optional<DebitTarget> target, RecipeItemInputAllocation selectedAllocation) {
        ticket.requireServerThread();
        try {
            var allocation = selectedAllocation;
            boolean selected = allocation != null && allocation.matchesInstances(batch.instances());
            if (!selected || !recipe.itemPayments().isEmpty() && allocation.paymentWitness() == null) {
                allocation = jointAllocation(ticket, recipe, batch).orElse(null);
                selected = false;
            }
            if (allocation == null) {
                return Optional.empty();
            }
            var witness = allocation.paymentWitness();
            // Production starters pass the allocation prepared by search/admission.
            // Materialize only its selected physical addresses from this ticket; the
            // complete scan and allocation remain for direct compatibility callers
            // without a complete ordinary/tool witness.
            var slots = selected ? captureSelectedSlots(ticket, allocation, witness) : captureSlots(ticket, recipe);
            if (slots == null || !reserveOrdinaryAllocation(allocation, slots)) {
                return Optional.empty();
            }
            var slices = new ArrayList<RecipeItemCallbackService.InputItem>();
            if (witness == null ? !recipe.itemPayments()
                    .isEmpty() : !prepareWitness(recipe, batch, slots, target, slices, witness)) {
                return Optional.empty();
            }

            return Optional.of(List.copyOf(slices));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    private static List<Slot> captureSelectedSlots(RecipeExecutionTicket ticket, RecipeItemInputAllocation allocation, PaymentWitness witness) {
        var currentViews = inputViews(ticket);
        var selected = new HashMap<PhysicalSlot, Slot>();
        if (witness != null) {
            for (var operations : witness.tools()) {
                for (var operation : operations) {
                    var proof = operation.slot();
                    if (!addSelectedSlot(currentViews, selected, proof.hatch, proof.index, proof.hatch.itemKey(proof.index))) {
                        return null;
                    }
                }
            }
        }
        for (var slice : allocation.reservedSlices()) {
            if (!addSelectedSlot(currentViews, selected, slice.hatch(), slice.slot(), slice.key())) {
                return null;
            }
        }
        return new ArrayList<>(selected.values());
    }

    static Map<Object, List<RecipeHatchSnapshot>> inputViews(RecipeExecutionTicket ticket) {
        ticket.requireServerThread();
        var views = new HashMap<Object, List<RecipeHatchSnapshot>>();
        for (var hatch : ticket.hatches()) {
            if (hatch.kind() == HatchKind.ITEM_INPUT) {
                views.computeIfAbsent(hatch.physicalIdentity(), ignored -> new ArrayList<>()).add(hatch);
            }
        }
        return views;
    }

    /**
     * Rebind one captured slice to the same physical view and exact component key.
     */
    static RecipeHatchSnapshot bindInputSlot(Map<Object, List<RecipeHatchSnapshot>> views, RecipeHatchSnapshot expected, int index, ItemResourceKey key) {
        var current = views.getOrDefault(expected.physicalIdentity(), List.of()).stream().filter(expected::samePaymentView)
                .findFirst().orElse(null);
        if (current == null || index < 0 || index >= current.itemSlotCount() || !key.equals(current.itemKey(index)) || current.itemAmount(index) <= 0) {
            return null;
        }
        return current;
    }

    private static boolean addSelectedSlot(Map<Object, List<RecipeHatchSnapshot>> currentViews, Map<PhysicalSlot, Slot> selected, RecipeHatchSnapshot expectedView, int index, ItemResourceKey expectedKey) {
        var currentView = bindInputSlot(currentViews, expectedView, index, expectedKey);
        if (currentView == null) {
            return false;
        }
        var stack = currentView.copyItem(index);
        if (stack.isEmpty()) {
            return false;
        }
        var physical = new PhysicalSlot(currentView.physicalIdentity(), index);
        var existing = selected.get(physical);
        if (existing != null) {
            return ItemStack.isSameItemSameComponents(existing.initialProof, stack) && existing.initialProof.getCount() == stack.getCount() && existing.hatch.itemAmount(existing.index) == currentView.itemAmount(index);
        }
        selected.put(physical, new Slot(currentView, index, stack));
        return true;
    }

    private static List<Slot> captureSlots(RecipeExecutionTicket ticket, MachineRecipe recipe) {
        var inputTypes = new HashMap<String, Set<Item>>();
        for (var input : recipe.inputs()) {
            var candidates = input.matcher().map(ItemInputMatcher::candidates)
                    .orElseGet(() -> List.of(input.ingredientStack()));
            for (var candidate : candidates) {
                inputTypes.computeIfAbsent(input.selector(), ignored -> new HashSet<>()).add(candidate.getItem());
            }
        }
        var slots = new ArrayList<Slot>();
        var seen = new HashSet<PhysicalSlot>();
        for (var hatch : ticket.hatches()) {
            if (hatch.kind() != HatchKind.ITEM_INPUT) {
                continue;
            }
            var identity = hatch.physicalIdentity();
            var types = inputTypes.get(hatch.selector());
            for (int index = 0; index < hatch.itemSlotCount(); index++) {
                if (hatch.itemAmount(index) > 0 && seen.add(new PhysicalSlot(identity, index)) && types != null && hatch.hasItemType(index, types)) {
                    slots.add(new Slot(hatch, index, hatch.copyItem(index)));
                }
            }
        }

        return slots;
    }

    private static boolean reserveOrdinaryAllocation(RecipeItemInputAllocation allocation, List<Slot> slots) {
        var physical = new HashMap<PhysicalSlot, Slot>();
        var patternBalances = new HashMap<PhysicalSlot, Long>();
        for (var slot : slots) {
            physical.put(new PhysicalSlot(slot.hatch.physicalIdentity(), slot.index), slot);
        }
        for (var slice : allocation.reservedSlices()) {
            var address = new PhysicalSlot(slice.hatch().physicalIdentity(), slice.slot());
            var slot = physical.get(address);
            if (slot == null || slot.remainingProof.isEmpty()) {
                return false;
            }
            if (slot.hatch.patternInput()) {
                long available = patternBalances.getOrDefault(address, slot.hatch.itemAmount(slot.index));
                if (slice.count() > available) {
                    return false;
                }
                patternBalances.put(address, available - slice.count());
                continue;
            }
            if (slice.count() > slot.remainingProof.getCount()) {
                return false;
            }
            slot.remainingProof = slot.remainingProof
                    .copyWithCount(Math.toIntExact(slot.remainingProof.getCount() - slice.count()));
        }
        return true;
    }

    private static boolean prepareWitness(MachineRecipe recipe, Batch batch, List<Slot> slots, Optional<DebitTarget> target, List<RecipeItemCallbackService.InputItem> slices, PaymentWitness witness) {
        var physical = new HashMap<PhysicalSlot, Slot>();
        for (var slot : slots) {
            physical.put(new PhysicalSlot(slot.hatch.physicalIdentity(), slot.index), slot);
        }
        var tools = recipe.itemPayments().tools();
        if (witness.tools().size() != tools.size()) {
            return false;
        }
        for (int index = 0; index < tools.size(); index++) {
            var tool = tools.get(index);
            var input = recipe.inputs().get(tool.row());
            long required = batch.quantity(input.amount(), input.parallelUnaffected());
            var operations = new ArrayList<ToolOperation>();
            for (var proof : witness.tools().get(index)) {
                var slot = physical.get(new PhysicalSlot(proof.slot().hatch.physicalIdentity(), proof.slot().index));
                if (slot == null || !slot.hatch.selector().equals(input.selector()) || slot.hatch.patternInput() || proof.amount() > required || !toolMatches(input, slot.remainingProof) || proof.amount() > toolCapacity(slot.remainingProof, tool.durability())) {
                    return false;
                }
                slices.add(new RecipeItemCallbackService.InputItem(tool.row(), slot.remainingProof, proof.amount()));
                var operation = new ToolOperation(slot, proof.amount(), tool.durability());
                operations.add(operation);
                slot.remainingProof = damaged(slot.remainingProof, proof.amount(), tool.durability());
                required -= proof.amount();
            }
            if (required != 0) {
                return false;
            }
            if (target.isPresent()) {
                var debit = target.orElseThrow();
                long count = sampledQuantity(
                        input.amount(),
                        batch.attempts(input.parallelUnaffected()),
                        input.chance(),
                        debit.seed() ^ TOOL_SEED ^ tool.row());
                applyTools(operations, count, debit.replacements());
            }
        }

        return true;
    }

    private static long sampledQuantity(long amount, int draws, double chance, long seed) {
        if (chance == 1) {
            return Math.multiplyExact(amount, draws);
        }
        if (chance == 0) {
            return 0;
        }
        var random = RandomSource.create(seed);
        long count = 0;
        for (int index = 0; index < draws; index++) {
            if (random.nextDouble() < chance) {
                count = Math.addExact(count, amount);
            }
        }

        return count;
    }

    private static void applyTools(List<ToolOperation> operations, long remaining, Map<String, NonNullList<ItemStack>> replacements) {
        for (var operation : operations) {
            if (remaining == 0) {
                break;
            }
            var slot = operation.slot();
            var contents = replacementContents(slot, replacements);
            long take = Math.min(operation.amount(), remaining);
            contents.set(slot.index, damaged(contents.get(slot.index), take, operation.durability()));
            remaining -= take;
        }
        if (remaining != 0) {
            throw new IllegalStateException("Tool payment differs from its full physical proof");
        }
    }

    private static NonNullList<ItemStack> replacementContents(Slot slot, Map<String, NonNullList<ItemStack>> replacements) {
        return replacements.computeIfAbsent(slot.hatch.partId(), ignored -> slot.hatch.copyItemContents());
    }

    private static boolean toolMatches(ItemAmount input, ItemStack actual) {
        if (actual.isEmpty() || !actual.isDamageableItem()) {
            return false;
        }
        var matcher = input.matcher().orElse(null);
        if (matcher != null) {
            return toolMatcherMatches(matcher, actual);
        }

        var prototype = input.ingredientStack();
        if (input.ignoresComponents()) {
            return actual.is(prototype.getItem());
        }
        return toolPrototypeMatches(prototype, actual);
    }

    private static boolean toolMatcherMatches(ItemInputMatcher matcher, ItemStack actual) {
        if (matcher instanceof ItemInputMatcher.Exact exact) {
            return toolPrototypeMatches(exact.prototype().item().orElseThrow(), actual);
        }
        if (matcher instanceof ItemInputMatcher.AnyOf anyOf) {
            return anyOf.values().stream().anyMatch(value -> toolMatcherMatches(value, actual));
        }

        // ItemId and Tag are the authoritative identity-only matchers. In
        // particular, Tag membership is already frozen by the published recipe.
        return matcher.matches(actual);
    }

    private static boolean toolPrototypeMatches(ItemStack prototype, ItemStack actual) {
        if (prototype.isEmpty() || !actual.is(prototype.getItem())) {
            return false;
        }
        var expected = prototype.copy();
        var candidate = actual.copy();
        expected.remove(DataComponents.DAMAGE);
        candidate.remove(DataComponents.DAMAGE);
        return ItemStack.isSameItemSameComponents(expected, candidate);
    }

    private static long toolCapacity(ItemStack stack, int durability) {
        if (stack.isEmpty() || !stack.isDamageableItem() || durability <= 0) {
            return 0;
        }
        return toolCapacity(stack.getCount(), stack.getMaxDamage(), stack.getDamageValue(), durability);
    }

    static long toolCapacity(int count, int maximum, int damage, int durability) {
        if (count < 1 || maximum < 1 || damage < 0 || damage >= maximum || durability < 1) {
            throw new IllegalArgumentException("Invalid durable tool state");
        }
        long first = operationsUntilBreak(maximum, damage, durability);
        long rest = operationsUntilBreak(maximum, 0, durability);
        return Math.addExact(first, Math.multiplyExact(count - 1L, rest));
    }

    static int minimumToolItems(ItemStack initial, List<ToolOperation> operations) {
        if (operations.isEmpty()) {
            return 0;
        }
        var amounts = new long[operations.size()];
        var durability = new int[operations.size()];
        for (int index = 0; index < operations.size(); index++) {
            amounts[index] = operations.get(index).amount();
            durability[index] = operations.get(index).durability();
        }
        return minimumToolItems(initial.getCount(), initial.getMaxDamage(), initial.getDamageValue(), amounts, durability);
    }

    static int minimumToolItems(int count, int maximum, int damage, long[] operations, int[] durability) {
        if (operations.length != durability.length || count < 1 || maximum < 1 || damage < 0 || damage >= maximum) {
            throw new IllegalArgumentException("Invalid tool allocation state");
        }
        int low = 1;
        int high = count;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (supportsToolOperations(middle, maximum, damage, operations, durability)) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        if (!supportsToolOperations(low, maximum, damage, operations, durability)) {
            throw new IllegalStateException("Reserved tool operations exceed their initial stack");
        }
        return low;
    }

    static long ordinaryCapacity(long initialItems, int minimumTools) {
        if (initialItems < 0 || minimumTools < 0 || minimumTools > initialItems) {
            throw new IllegalArgumentException("Special item reservation exceeds its physical stack");
        }
        return initialItems - minimumTools;
    }

    private static boolean supportsToolOperations(int count, int maximum, int damage, long[] operations, int[] durability) {
        int remaining = count;
        int currentDamage = damage;
        for (int index = 0; index < operations.length; index++) {
            if (operations[index] < 0 || durability[index] < 1 || remaining == 0 || operations[index] > toolCapacity(remaining, maximum, currentDamage, durability[index])) {
                return false;
            }
            var result = toolDamage(remaining, maximum, currentDamage, operations[index], durability[index]);
            remaining = result.count();
            currentDamage = result.damage();
        }
        return true;
    }

    record ToolDamage(int count, int damage) {}

    static ToolDamage toolDamage(int count, int maximum, int damage, long operations, int durability) {
        long capacity = toolCapacity(count, maximum, damage, durability);
        if (operations < 0 || operations > capacity) {
            throw new IllegalArgumentException("Tool payment exceeds available durability");
        }
        long first = operationsUntilBreak(maximum, damage, durability);
        if (operations < first) {
            return new ToolDamage(count, Math.toIntExact(damage + Math.multiplyExact(operations, durability)));
        }
        operations -= first;
        long perTool = operationsUntilBreak(maximum, 0, durability);
        int remaining = Math.toIntExact(count - 1L - operations / perTool);
        return new ToolDamage(
                remaining,
                remaining == 0 ? 0 : Math.toIntExact(Math.multiplyExact(operations % perTool, durability)));
    }

    private static long operationsUntilBreak(int maximum, int damage, int durability) {
        return 1 + ((long) maximum - damage - 1) / durability;
    }

    private static ItemStack damaged(ItemStack before, long operations, int durability) {
        var damaged = toolDamage(before.getCount(), before.getMaxDamage(), before.getDamageValue(), operations, durability);
        var result = before.copy();
        result.setCount(damaged.count());
        if (!result.isEmpty()) {
            result.setDamageValue(damaged.damage());
        }
        return result;
    }
}
