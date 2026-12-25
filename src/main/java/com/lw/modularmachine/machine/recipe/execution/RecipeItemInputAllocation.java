package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.allocation.ItemCapacityAllocation;
import com.lw.modularmachine.machine.recipe.allocation.PatternItemCapacityAllocation;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.ItemSlotRef;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import net.minecraft.world.item.ItemStack;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.RandomAccess;

/** Full ordinary input reservations, including rows that can sample zero. */
public final class RecipeItemInputAllocation {

    record PhysicalSlot(Object storage, int slot) {

        @Override
        public boolean equals(Object other) {
            return other instanceof PhysicalSlot value && Objects.equals(storage, value.storage) && slot == value.slot;
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hashCode(storage) + slot;
        }
    }

    private record Slice(RecipeHatchSnapshot hatch, int slot, ItemResourceKey key, long count) {}

    private record Row(int index, boolean checked, List<Slice> slices) {}

    record ReservedSlice(RecipeHatchSnapshot hatch, int slot, ItemResourceKey key, long count) {}

    private final Row[] rows;
    private final int instances;
    private final MatchingSlots matchingSlots;
    private final RecipeItemPayments.PaymentWitness paymentWitness;

    private RecipeItemInputAllocation(Row[] rows, int instances, MatchingSlots matchingSlots) {
        this(rows, instances, matchingSlots, null);
    }

    private RecipeItemInputAllocation(Row[] rows, int instances, MatchingSlots matchingSlots, RecipeItemPayments.PaymentWitness paymentWitness) {
        this.rows = rows;
        this.instances = instances;
        this.matchingSlots = matchingSlots;
        this.paymentWitness = paymentWitness;
    }

    RecipeItemInputAllocation withPaymentWitness(RecipeItemPayments.PaymentWitness witness) {
        return new RecipeItemInputAllocation(rows, instances, matchingSlots, witness);
    }

    RecipeItemPayments.PaymentWitness paymentWitness() {
        return paymentWitness;
    }

    MatchingSlots matchingSlots() {
        return matchingSlots;
    }

    public static boolean required(MachineRecipe recipe) {
        return recipe != null && (recipe.inputs().stream()
                .anyMatch(input -> input.matcher().isPresent() || input.allocation() == ItemAllocationMode.SINGLE_KEY) || recipe.inputs().size() - recipe.itemPayments().tools().size() > 1 || RecipeItemPreparation.hasInputChecker(recipe));
    }

    public static Cursor begin(MachineRecipe recipe, RecipeExecutionTicket ticket, int instances, boolean aggregate) {
        return new Cursor(recipe, null, ticket, instances, aggregate, null);
    }

    public static Cursor begin(RecipeCandidate<ItemResourceKey> candidate, RecipeExecutionTicket ticket, int instances, boolean aggregate) {
        return new Cursor(null, candidate, ticket, instances, aggregate, null);
    }

    /** Occupied slots of this exact group and capture, in physical slot order. */
    public static Cursor begin(MachineRecipe recipe, RecipeExecutionTicket ticket, int instances, boolean aggregate, MatchingSlots matches) {
        return new Cursor(recipe, null, ticket, instances, aggregate, matches);
    }

    /** Physical matches are valid only on the hatch snapshots that supplied them. */
    public static final class MatchingSlots {

        private record Match(int index, ItemResourceKey key) {}

        private final Map<RecipeHatchSnapshot, List<Match>> byHatch = new IdentityHashMap<>();

        public void include(RecipeHatchSnapshot hatch) {
            byHatch.computeIfAbsent(hatch, ignored -> new ArrayList<>());
        }

        public void add(RecipeHatchSnapshot hatch, int index, ItemResourceKey key) {
            byHatch.computeIfAbsent(hatch, ignored -> new ArrayList<>()).add(new Match(index, key));
        }
    }

    public static Cursor beginSelected(RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, RecipeExecutionTicket ticket, MatchingSlots matches) {
        return new Cursor(definition, candidate, ticket, 1, false, matches);
    }

    static Cursor beginJointSelected(RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, RecipeExecutionTicket ticket, int instances, boolean aggregate, MatchingSlots matches, Map<PhysicalSlot, Long> capacityOverrides) {
        return new Cursor(definition, candidate, ticket, instances, aggregate, matches, capacityOverrides);
    }

    static Cursor beginWithCapacities(MachineRecipe recipe, RecipeExecutionTicket ticket, int instances, boolean aggregate, Map<PhysicalSlot, Long> capacityOverrides) {
        return new Cursor(recipe, null, ticket, instances, aggregate, null, capacityOverrides);
    }

    static Cursor beginBatch(RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, RecipeExecutionTicket ticket, int count, boolean aggregate, RecipeItemInputAllocation selected) {
        return new Cursor(
                definition,
                candidate,
                ticket,
                count,
                aggregate,
                selected == null ? null : selected.matchingSlots);
    }

    public static Optional<RecipeItemInputAllocation> capture(MachineRecipe recipe, RecipeExecutionTicket ticket, int instances, boolean aggregate) {
        return capture(recipe, ticket, instances, aggregate, Map.of());
    }

    static Optional<RecipeItemInputAllocation> capture(MachineRecipe recipe, RecipeExecutionTicket ticket, int instances, boolean aggregate, Map<PhysicalSlot, Long> capacityOverrides) {
        try (var cursor = new Cursor(recipe, null, ticket, instances, aggregate, null, capacityOverrides)) {
            while (!cursor.complete()) {
                if (cursor.advance(Integer.MAX_VALUE) == 0) {
                    throw new IllegalStateException(
                            "Synchronous input capture is waiting for solver memory; use a resumable cursor");
                }
            }
            return cursor.allocation();
        }
    }

    /**
     * Scans each input slot once. Exact and item-only views draw from the same
     * physical balance.
     */
    public static final class Cursor implements AutoCloseable {

        private record Slot(
                            RecipeHatchSnapshot hatch,
                            int index,
                            ItemResourceKey key,
                            PhysicalSlot physical,
                            ItemStack stack,
                            List<RecipeHatchSnapshot> views,
                            long declaredAmount) {}

        private record ViewSequence(int previous, RecipeHatchSnapshot view) {

            @Override
            public boolean equals(Object other) {
                return other instanceof ViewSequence sequence && previous == sequence.previous && view == sequence.view;
            }

            @Override
            public int hashCode() {
                return 31 * previous + System.identityHashCode(view);
            }
        }

        private record SupplyClass(ItemResourceKey key, Object storage, int views) {}

        private final MachineRecipe recipe;
        private final RecipeCandidate<ItemResourceKey> candidate;
        private final RecipeExecutionTicket ticket;
        private int instances;
        private final boolean aggregate;
        private final MatchingSlots matchingSlots;
        private final Map<PhysicalSlot, Long> capacityOverrides;
        private final BitSet checked = new BitSet();
        private final BitSet modifiedInputs = new BitSet();
        private Row[] rows;
        private final ItemResourceKey[] keys;
        private final long[] amounts;
        private final long[] baseAmounts;
        private final boolean[] fixedAmounts;
        private final List<Slot> slots = new ArrayList<>();
        private final Map<PhysicalSlot, Slot> captured = new HashMap<>();
        private final Map<ViewSequence, Integer> viewSequences = new HashMap<>();
        private final SingleKeyInputChoices<ItemResourceKey> singleKeys;
        private int callbackIndex;
        private int declarationIndex;
        private int hatchIndex;
        private int slotIndex;
        private int matchRow;
        private int matchSlot;
        private int buildIndex;
        private int supplyView;
        private int supplySequence;
        private int choiceSlot;
        private int choiceView;
        private long[] capacities;
        private long[] receiptRequired;
        private long[] demands;
        private Object[] equivalenceKeys;
        private ItemCapacityAllocation solver;
        private PatternItemCapacityAllocation patternSolver;
        private boolean canonicalAllocation;
        private boolean hasSingleKey;
        private boolean retargeting;
        private boolean capturedAll;
        private boolean choicesCaptured;
        private boolean choicesReady;
        private boolean complete;
        private boolean closed;
        private RecipeItemInputAllocation result;

        private Cursor(MachineRecipe recipe, RecipeCandidate<ItemResourceKey> candidate, RecipeExecutionTicket ticket, int instances, boolean aggregate, MatchingSlots matchingSlots) {
            this(recipe, candidate, ticket, instances, aggregate, matchingSlots, Map.of());
        }

        private Cursor(MachineRecipe recipe, RecipeCandidate<ItemResourceKey> candidate, RecipeExecutionTicket ticket, int instances, boolean aggregate, MatchingSlots matchingSlots, Map<PhysicalSlot, Long> capacityOverrides) {
            if (instances < 1) {
                throw new IllegalArgumentException("Positive input reservation count required");
            }
            this.recipe = recipe;
            this.candidate = candidate;
            this.ticket = ticket;
            this.instances = instances;
            this.aggregate = aggregate;
            this.matchingSlots = matchingSlots;
            this.capacityOverrides = capacityOverrides;
            // Preserve begin-time rejection without rescanning all callbacks for
            // every input row. The budgeted pass below records the actual row flags.
            if (recipe != null) {
                for (var binding : recipe.scriptOptions().itemCallbacks()) {
                    if (binding.io() == RecipeModifier.Io.INPUT && !recipe.itemPayments().isTool(binding.row())) {
                        recipe.inputs().get(binding.row()).allocation().effective(true);
                    }
                }
            }
            // Candidate-only callers do not carry the callback declaration proof.
            canonicalAllocation = recipe == null;
            rows = new Row[recipe != null ? recipe.inputs().size() : candidate.inputs().size()];
            keys = new ItemResourceKey[rows.length];
            amounts = new long[rows.length];
            baseAmounts = new long[rows.length];
            fixedAmounts = new boolean[rows.length];
            singleKeys = new SingleKeyInputChoices<>(rows.length, (row, key) -> keys[row].matchesValue(key));
            var source = ticket.patternSource();
            if (source != null && source.container() != null && source.startLimit() < instances) {
                complete = true;
            }
        }

        public boolean complete() {
            return complete;
        }

        public Optional<RecipeItemInputAllocation> allocation() {
            if (!complete) {
                throw new IllegalStateException("Input reservation is still in progress");
            }
            return Optional.ofNullable(result);
        }

        boolean reusable() {
            return !closed && complete && patternSolver == null && !canonicalAllocation && !hasSingleKey && solver != null && solver.reusable();
        }

        @Override
        public void close() {
            closed = true;
            closeSolvers();
            slots.clear();
            captured.clear();
            viewSequences.clear();
            capacities = null;
            receiptRequired = null;
            demands = null;
            equivalenceKeys = null;
        }

        private void closeSolvers() {
            if (solver != null) {
                solver.close();
                solver = null;
            }
            if (patternSolver != null) {
                patternSolver.close();
                patternSolver = null;
            }
        }

        /** Only count changes within this captured static mixed input problem. */
        void retarget(int instances) {
            if (instances < 1 || !reusable()) {
                throw new IllegalStateException("Input allocation cannot reuse this count probe");
            }
            solver.retainForReuse();
            this.instances = instances;
            rows = new Row[rows.length];
            demands = new long[rows.length];
            declarationIndex = 0;
            matchRow = 0;
            matchSlot = 0;
            result = null;
            complete = false;
            retargeting = true;
        }

        public int advance(int budget) {
            ticket.requireServerThread();
            if (closed) {
                throw new IllegalStateException("Item input allocation is closed");
            }
            if (budget < 0) {
                throw new IllegalArgumentException("Negative input reservation budget");
            }
            int used = 0;
            while (!complete && used < budget) {
                if (!retargeting && choicesCaptured && !choicesReady) {
                    used += singleKeys.advance(budget - used);
                    if (singleKeys.exhausted()) {
                        complete = true;
                    } else if (singleKeys.ready()) {
                        choicesReady = true;
                    }
                    continue;
                }
                if (!retargeting && solver != null && !solver.complete()) {
                    int work = solver.advance(budget - used);
                    used += work;
                    if (work == 0) {
                        break;
                    }
                    continue;
                }
                if (patternSolver != null && !patternSolver.complete()) {
                    int work = patternSolver.advance(budget - used);
                    used += work;
                    if (work == 0) {
                        break;
                    }
                    continue;
                }
                used++;
                if (retargeting) {
                    retargetDemand();
                } else if (recipe != null && callbackIndex < recipe.scriptOptions().itemCallbacks().size()) {
                    var binding = recipe.scriptOptions().itemCallbacks().get(callbackIndex++);
                    if (binding.io() == RecipeModifier.Io.INPUT) {
                        if (binding.checker().isPresent()) {
                            checked.set(binding.row());
                        }
                        if (!binding.modifiers().isEmpty()) {
                            modifiedInputs.set(binding.row());
                        }
                        if (binding.checker().isPresent() || !binding.modifiers().isEmpty()) {
                            canonicalAllocation = true;
                        }
                    }
                } else if (declarationIndex < rows.length) {
                    prepareDeclaration(declarationIndex++);
                } else if (!capturedAll) {
                    scanNextSlot();
                } else if (!choicesCaptured) {
                    prepareSingleKeys();
                } else if (solver == null && patternSolver == null) {
                    buildSolver();
                } else if (!(patternSolver == null ? solver.feasible() : patternSolver.feasible())) {
                    nextChoice();
                } else {
                    appendSlice();
                }
            }
            return used;
        }

        private boolean singleKey(int row) {
            if (recipe == null || recipe.itemPayments().isTool(row)) {
                return false;
            }
            var input = recipe.inputs().get(row);
            boolean prototypeCallback = checked.get(row) || modifiedInputs.get(row);
            // The existing native item-only checker vetoes canonical physical slices,
            // including different component keys. This is not a mixed matcher callback.
            if (input.allocation() == ItemAllocationMode.AUTO && input.matcher().isEmpty() && input.ignoresComponents() && checked.get(row) && !modifiedInputs.get(row)) {
                return false;
            }
            var effective = input.allocation().effective(prototypeCallback);
            return effective == ItemAllocationMode.SINGLE_KEY && (input.matcher().isPresent() || input.ignoresComponents() || prototypeCallback);
        }

        private void prepareDeclaration(int row) {
            ItemResourceKey key;
            long amount;
            boolean fixed;
            if (recipe == null) {
                var input = candidate.inputs().get(row);
                key = input.key();
                amount = input.count();
                fixed = input.parallelUnaffected();
            } else {
                if (recipe.itemPayments().isTool(row)) {
                    return;
                }
                var input = recipe.inputs().get(row);
                key = input.matcher().isPresent() ? ItemResourceKey
                        .ofMatcher(input.matcher().orElseThrow(), input.selector()) :
                        ItemResourceKey
                                .of(input.ingredientStack(), ticket.level().registryAccess()).withSelector(input.selector());
                if (input.matcher().isEmpty() && input.ignoresComponents()) {
                    key = key.ignoringComponents();
                    // Native item-only rows retain the same physical selection with or
                    // without a checker; that canonical contract predates matcher input.
                    canonicalAllocation = true;
                }
                amount = input.amount();
                fixed = input.parallelUnaffected();
            }
            long count = fixed && aggregate ? 1L : instances;
            if (amount > Long.MAX_VALUE / count) {
                complete = true;
                return;
            }
            amounts[row] = amount * count;
            baseAmounts[row] = amount;
            fixedAmounts[row] = fixed;
            keys[row] = key;
            rows[row] = new Row(row, checked.get(row), new ArrayList<>());
            if (singleKey(row)) {
                singleKeys.require(row, key.selector());
                hasSingleKey = true;
            }
        }

        private void retargetDemand() {
            if (declarationIndex == rows.length) {
                solver.retarget(demands);
                retargeting = false;
                return;
            }
            int row = declarationIndex++;
            long count = fixedAmounts[row] && aggregate ? 1L : instances;
            if (baseAmounts[row] > Long.MAX_VALUE / count) {
                retargeting = false;
                complete = true;
                return;
            }
            amounts[row] = baseAmounts[row] * count;
            demands[solverRow(row)] = amounts[row];
            rows[row] = new Row(row, false, new ArrayList<>());
        }

        private void scanNextSlot() {
            if (hatchIndex == ticket.hatches().size()) {
                capturedAll = true;
                return;
            }
            var hatch = ticket.hatches().get(hatchIndex);
            // A newly bound ticket has different snapshot identities. It must scan
            // its fresh inventory even when a previous witness supplied an index.
            var matches = matchingSlots == null ? null : matchingSlots.byHatch.get(hatch);
            if (hatch.kind() != HatchKind.ITEM_INPUT || slotIndex == (matches == null ? hatch.itemSlotCount() : matches.size())) {
                hatchIndex++;
                slotIndex = 0;
                return;
            }
            int index;
            ItemResourceKey key;
            if (matches == null) {
                index = slotIndex++;
                key = hatch.itemKey(index);
            } else {
                var match = matches.get(slotIndex++);
                index = match.index();
                key = match.key();
            }
            var physical = new PhysicalSlot(hatch.physicalIdentity(), index);
            if (key != null) {
                var previous = captured.get(physical);
                if (previous == null) {
                    var views = new ArrayList<RecipeHatchSnapshot>();
                    views.add(hatch);
                    var stack = hatch.copyItem(index).copyWithCount(1);
                    var source = ticket.patternSource();
                    long declared = 0;
                    if (source != null && source.container() != null && source.definition() != null) {
                        var patternKey = hatch.patternInput() && !hatch.independentPatternStorage() ? hatch
                                .patternKey(index) :
                                PatternResourceKey
                                        .capture(new NetworkHatchResource.Item(stack), ticket.level().registryAccess());
                        declared = source.definition().inputs().getOrDefault(patternKey, 0L);
                    }
                    var slot = new Slot(hatch, index, key, physical, stack, views, declared);
                    captured.put(physical, slot);
                    slots.add(slot);
                } else {
                    previous.views().add(hatch);
                }
            }
        }

        private boolean matches(int row, int supply) {
            var slot = slots.get(supply);
            if (keys[row] == null || view(row, slot) == null || !keys[row].matches(slot.stack())) {
                return false;
            }
            return !singleKeys.required(row) || singleKeys.selected(row).equals(slot.key());
        }

        private RecipeHatchSnapshot view(int row, Slot slot) {
            for (var view : slot.views()) {
                if (keys[row].selector().equals(view.selector())) {
                    var source = ticket.patternSource();
                    if (source != null && source.container() != null && slot.declaredAmount() > 0 && source.selector().equals(view.selector()) && (!view.patternInput() || view.independentPatternStorage())) {
                        // A declared exact key belongs to this receipt share. Ordinary or
                        // independent storage cannot supplement it for this gateway.
                        continue;
                    }
                    return view;
                }
            }
            return null;
        }

        private void prepareSingleKeys() {
            if (!hasSingleKey || choiceSlot == slots.size()) {
                singleKeys.seal();
                choicesCaptured = true;
                return;
            }
            var slot = slots.get(choiceSlot);
            if (choiceView == slot.views().size()) {
                choiceSlot++;
                choiceView = 0;
            } else {
                // Domains follow physical slot order, including aliases visible only
                // through a later snapshot. Keep the original exact key as identity.
                singleKeys.add(slot.views().get(choiceView++).selector(), slot.key());
            }
        }

        private void buildSolver() {
            if (capacities == null) {
                capacities = new long[slots.size()];
                if (ticket.patternSource() != null && ticket.patternSource().container() != null) {
                    receiptRequired = new long[slots.size()];
                }
                demands = new long[rows.length];
                if (!canonicalAllocation && equivalenceKeys == null) {
                    equivalenceKeys = new Object[slots.size()];
                }
                buildIndex = 0;
            } else if (buildIndex < capacities.length) {
                var slot = slots.get(buildIndex);
                if (!canonicalAllocation && equivalenceKeys[buildIndex] == null) {
                    if (supplyView < slot.views().size()) {
                        // Intern one sequence link per work unit. Comparing complete view
                        // lists here would hide an unbounded alias scan inside key hashing.
                        var link = new ViewSequence(supplySequence, slot.views().get(supplyView++));
                        supplySequence = viewSequences.computeIfAbsent(link, ignored -> viewSequences.size() + 1);
                        return;
                    }
                    // Identical snapshots retain source, selector and pattern-order
                    // eligibility. Exact components and physical storage remain separate.
                    equivalenceKeys[buildIndex] = new SupplyClass(slot.key(), slot.physical().storage(), supplySequence);
                    supplyView = 0;
                    supplySequence = 0;
                }
                long capacity = capacityOverrides.getOrDefault(slot.physical(), slot.hatch().itemAmount(slot.index()));
                if (receiptRequired != null && slot.hatch().patternInput() && !slot.hatch().independentPatternStorage()) {
                    long expected = slot.declaredAmount() > Long.MAX_VALUE / instances ? Long.MAX_VALUE : slot
                            .declaredAmount() * instances;
                    receiptRequired[buildIndex] = expected;
                    capacity = Math.min(capacity, expected);
                }
                capacities[buildIndex++] = capacity;
            } else if (buildIndex - capacities.length < demands.length) {
                int row = buildIndex++ - capacities.length;
                demands[row] = amounts[declarationRow(row)];
            } else {
                ItemCapacityAllocation.Matches matches = (row, supply) -> matches(declarationRow(row), supply);
                if (receiptRequired == null) {
                    solver = canonicalAllocation ? ItemCapacityAllocation.canonical(
                            capacities,
                            demands,
                            matches) : new ItemCapacityAllocation(capacities, demands, matches, equivalenceKeys);
                } else {
                    patternSolver = new PatternItemCapacityAllocation(
                            capacities,
                            demands,
                            receiptRequired,
                            matches,
                            equivalenceKeys,
                            canonicalAllocation);
                }
                matchRow = 0;
                matchSlot = 0;
            }
        }

        // Keep the legacy first item-only row after exact reservations. A checker
        // observes this canonical allocation once; it does not reorder rejected slices.
        private int declarationRow(int solverRow) {
            return keys.length > 0 && keys[0] != null && keys[0].ignoresComponents() ? (solverRow + 1) % rows.length : solverRow;
        }

        private int solverRow(int declarationRow) {
            return keys.length > 0 && keys[0] != null && keys[0]
                    .ignoresComponents() ? (declarationRow == 0 ? rows.length - 1 : declarationRow - 1) : declarationRow;
        }

        private void nextChoice() {
            if (!hasSingleKey) {
                // A failed mixed proof still owns its legal partial flow for retarget.
                complete = true;
                if (patternSolver != null || canonicalAllocation) {
                    closeSolvers();
                } else {
                    solver.cacheForReuse();
                }
                return;
            }
            singleKeys.beginNext();
            choicesReady = false;
            closeSolvers();
            capacities = null;
            receiptRequired = null;
        }

        private void appendSlice() {
            if (matchRow == rows.length) {
                result = new RecipeItemInputAllocation(rows, instances, matchingSlots);
                complete = true;
                if (patternSolver != null || canonicalAllocation || hasSingleKey) {
                    closeSolvers();
                } else {
                    solver.cacheForReuse();
                }
            } else if (rows[matchRow] == null || matchSlot == slots.size()) {
                matchRow++;
                matchSlot = 0;
            } else {
                int supply = matchSlot++;
                long count = patternSolver == null ? solver.allocated(solverRow(matchRow), supply) : patternSolver
                        .allocated(solverRow(matchRow), supply);
                if (count > 0) {
                    var slot = slots.get(supply);
                    var hatch = view(matchRow, slot);
                    rows[matchRow].slices().add(new Slice(hatch, slot.index(), slot.key().withSelector(hatch.selector()), count));
                }
            }
        }
    }

    boolean matchesInstances(int count) {
        return instances == count;
    }

    void appendCheckerSlices(List<RecipeItemCallbackService.InputItem> target) {
        for (var row : rows) {
            if (row != null && row.checked()) {
                for (var slice : row.slices()) {
                    target.add(
                            new RecipeItemCallbackService.InputItem(row.index(), slice.hatch().copyItem(slice.slot()), slice.count()));
                }
            }
        }
    }

    /**
     * Final checks inspect current stacks while retaining the captured physical
     * slices.
     */
    boolean appendCheckerSlices(RecipeExecutionTicket ticket, List<RecipeItemCallbackService.InputItem> target) {
        var views = RecipeItemPayments.inputViews(ticket);
        var available = new HashMap<PhysicalSlot, Long>();
        var reserved = new HashMap<PhysicalSlot, Long>();
        for (var row : rows) {
            if (row == null) {
                continue;
            }
            for (var slice : row.slices()) {
                var current = RecipeItemPayments.bindInputSlot(views, slice.hatch(), slice.slot(), slice.key());
                if (current == null) {
                    return false;
                }
                var address = new PhysicalSlot(current.physicalIdentity(), slice.slot());
                long count = current.itemAmount(slice.slot());
                var previous = available.putIfAbsent(address, count);
                long claimed = reserved.getOrDefault(address, 0L);
                if (previous != null && previous != count || slice.count() > count - claimed) {
                    return false;
                }
                reserved.put(address, claimed + slice.count());
                if (row.checked()) {
                    target
                            .add(new RecipeItemCallbackService.InputItem(row.index(), current.copyItem(slice.slot()), slice.count()));
                }
            }
        }
        return true;
    }

    public DeductionCursor beginDeductions(long[] sampled) {
        return new DeductionCursor(sampled);
    }

    List<ReservedSlice> reservedSlices() {
        var result = new ArrayList<ReservedSlice>();
        for (var row : rows) {
            if (row != null) {
                for (var slice : row.slices()) {
                    result.add(new ReservedSlice(slice.hatch(), slice.slot(), slice.key(), slice.count()));
                }
            }
        }
        return List.copyOf(result);
    }

    List<RecipeStartPlan.Deduction> deductions(long[] sampled) {
        var cursor = beginDeductions(sampled);
        while (!cursor.complete()) {
            cursor.advance(Integer.MAX_VALUE);
        }
        return cursor.deductions();
    }

    /**
     * Converts one reserved slice or visits one declaration row per unit of work.
     */
    public final class DeductionCursor {

        private final long[] sampled;
        private final Map<ItemSlotRef, Integer> slotIndices = new HashMap<>();
        private final ArrayList<RecipeStartPlan.Deduction> debits = new ArrayList<>();
        private int rowIndex;
        private int ordinal;
        private int sliceIndex;
        private long remaining;
        private List<RecipeStartPlan.Deduction> result;

        private DeductionCursor(long[] sampled) {
            if (sampled.length > rows.length) {
                throw new IllegalArgumentException("Too many sampled input rows");
            }
            this.sampled = sampled.clone();
        }

        public boolean complete() {
            return result != null;
        }

        public List<RecipeStartPlan.Deduction> deductions() {
            if (!complete()) {
                throw new IllegalStateException("Input deductions are still in progress");
            }
            return result;
        }

        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative input deduction budget");
            }
            int used = 0;
            while (!complete() && used < budget) {
                used++;
                if (remaining > 0) {
                    takeNextSlice();
                } else if (rowIndex < rows.length) {
                    if (rows[rowIndex++] != null) {
                        if (ordinal == sampled.length || sampled[ordinal] < 0) {
                            throw new IllegalArgumentException("Invalid sampled input row");
                        }
                        remaining = sampled[ordinal++];
                        sliceIndex = 0;
                    }
                } else {
                    if (ordinal != sampled.length) {
                        throw new IllegalArgumentException("Too many sampled input rows");
                    }
                    result = new FrozenDeductions(debits);
                }
            }
            return used;
        }

        private void takeNextSlice() {
            var slices = rows[rowIndex - 1].slices();
            if (sliceIndex == slices.size()) {
                throw new IllegalArgumentException("Sampled input exceeds its reserved row");
            }
            var slice = slices.get(sliceIndex++);
            long take = Math.min(remaining, slice.count());
            var slot = new ItemSlotRef(slice.hatch().partId(), slice.slot());
            var index = slotIndices.putIfAbsent(slot, debits.size());
            if (index == null) {
                debits.add(new RecipeStartPlan.Deduction(slot, slice.key(), take));
            } else {
                var previous = debits.get(index);
                debits.set(index, new RecipeStartPlan.Deduction(slot, slice.key(), Math.addExact(previous.count(), take)));
            }
            remaining -= take;
        }
    }

    /**
     * Completed cursors transfer their private lists directly to the start plan.
     */
    static List<RecipeStartPlan.Deduction> freezeDeductions(List<RecipeStartPlan.Deduction> deductions) {
        return deductions instanceof FrozenDeductions ? deductions : List.copyOf(deductions);
    }

    private static final class FrozenDeductions extends AbstractList<RecipeStartPlan.Deduction> implements RandomAccess {

        private final List<RecipeStartPlan.Deduction> entries;

        private FrozenDeductions(List<RecipeStartPlan.Deduction> entries) {
            this.entries = entries;
        }

        @Override
        public RecipeStartPlan.Deduction get(int index) {
            return entries.get(index);
        }

        @Override
        public int size() {
            return entries.size();
        }
    }
}
