package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceStartLeases;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.ChemicalResourceKey;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Internal physical chemical accounting shared by ordinary and factory
 * transactions.
 */
public final class ChemicalTransactions {

    private ChemicalTransactions() {}

    public record InputDebit(RecipeHatchSnapshot hatch, long amount) {

        public InputDebit {
            Objects.requireNonNull(hatch, "port");
            if (amount <= 0) {
                throw new IllegalArgumentException("Selected Chemical input debit must be positive");
            }
        }
    }

    public static List<ChemicalRequirement> scaled(List<ChemicalRequirement> requirements, int instances) {
        return requirements.stream().map(value -> value.scaled(instances)).toList();
    }

    /**
     * Binds a completed input witness without searching the captured tanks again.
     */
    public static Batch inputsSelected(List<InputDebit> debits) {
        var changes = new LinkedHashMap<Object, Change>();
        for (var debit : debits) {
            var hatch = debit.hatch();
            var captured = hatch.chemical();
            if (hatch.kind() != HatchKind.CHEMICAL_INPUT || captured.isEmpty()) {
                return null;
            }
            var address = hatch.physicalIdentity();
            var previous = changes.get(address);
            if (previous != null && (previous.hatch().revision() != hatch.revision() || !previous.hatch().chemical().equals(captured) || !previous.amount().chemical().equals(captured.chemical()))) {
                return null;
            }
            long reserved = Math.addExact(previous == null ? 0 : previous.amount().amount(), debit.amount());
            if (reserved > captured.amount()) {
                return null;
            }
            changes.put(address, new Change(hatch, captured.withAmount(reserved)));
        }
        return new Batch(List.copyOf(changes.values()), false);
    }

    public static Batch outputs(RecipeExecutionTicket ticket, Map<String, ChemicalStackData> additions) {
        var changes = new ArrayList<Change>();
        var found = new HashSet<Object>();
        for (var hatch : ticket.hatches()) {
            var amount = additions.get(hatch.partId());
            if (amount != null) {
                if (hatch.kind() != HatchKind.CHEMICAL_OUTPUT || !found.add(hatch.physicalIdentity())) {
                    throw new IllegalStateException("Invalid chemical output identity");
                }
                changes.add(new Change(hatch, amount));
            }
        }
        if (changes.size() != additions.size()) {
            throw new IllegalStateException("Missing chemical output port");
        }
        return new Batch(List.copyOf(changes), true);
    }

    static int arithmeticLimit(MachineRecipe definition, int limit, boolean aggregate) {
        try (var cursor = new ArithmeticCursor(definition, limit, aggregate)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
            return cursor.maximum();
        }
    }

    /**
     * Detached category totals; each row and completed-key bound shares owner work.
     */
    static final class ArithmeticCursor implements AutoCloseable {

        private List<List<ChemicalRequirement>> categories;
        private Map<ChemicalResourceKey, Long> totals = new LinkedHashMap<>();
        private Iterator<Long> amounts;
        private final boolean aggregate;
        private int limit;
        private int categoryIndex;
        private int rowIndex;
        private boolean done;
        private boolean closed;

        ArithmeticCursor(MachineRecipe definition, int limit, boolean aggregate) {
            this(definition.chemicals(), limit, aggregate);
        }

        ArithmeticCursor(ChemicalRecipeData chemicals, int limit, boolean aggregate) {
            categories = List.of(chemicals.inputs(), chemicals.outputs(), chemicals.perTick(), chemicals.perTickOutputs());
            this.limit = limit;
            this.aggregate = aggregate;
        }

        boolean complete() {
            return !closed && done;
        }

        int maximum() {
            if (!complete()) {
                throw new IllegalStateException("Chemical arithmetic is incomplete or closed");
            }
            return limit;
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed Chemical arithmetic or negative work");
            }
            int used = 0;
            try {
                while (!done && used < budget) {
                    used++;
                    if (amounts != null) {
                        if (amounts.hasNext()) {
                            limit = (int) Math.min(limit, Long.MAX_VALUE / amounts.next());
                        } else {
                            amounts = null;
                            totals = new LinkedHashMap<>();
                            rowIndex = 0;
                            done = ++categoryIndex == categories.size();
                        }
                    } else if (rowIndex < categories.get(categoryIndex).size()) {
                        var requirement = categories.get(categoryIndex).get(rowIndex++);
                        if (requirement.ignoreOutputCheck()) {
                            if (aggregate) {
                                limit = (int) Math.min(limit, Long.MAX_VALUE / requirement.amount());
                            }
                        } else {
                            totals.merge(
                                    new ChemicalResourceKey(requirement.chemical(), requirement.selector()),
                                    requirement.amount(),
                                    Math::addExact);
                        }
                    } else {
                        amounts = totals.values().iterator();
                    }
                }
                return used;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        @Override
        public void close() {
            closed = true;
            categories = null;
            totals = null;
            amounts = null;
        }
    }

    private record Change(RecipeHatchSnapshot hatch, ChemicalStackData amount) {}

    public static final class Batch implements PreparedRecipeResource.HatchBatch {

        private final List<Change> changes;
        private final boolean output;
        private final List<ResourceStartLeases.ChemicalStartLease> leases = new ArrayList<>();
        private final RecipeResourceTransaction resources = new RecipeResourceTransaction();
        private final RecipeResourceTransaction.Phase chemicals = resources.phase();

        private Batch(List<Change> changes, boolean output) {
            this.changes = changes;
            this.output = output;
        }

        @Override
        public void addPatterns(PatternInputTransaction patterns) {
            for (var change : changes) {
                if (change.hatch().patternInput()) {
                    if (output) {
                        throw new IllegalStateException("Pattern caches are not production outputs");
                    }
                    patterns.consumeChemical(change.hatch(), change.amount());
                }
            }
        }

        @Override
        public void reserveHatches() {
            for (var change : changes) {
                var hatch = change.hatch();
                if (hatch.patternInput()) {
                    continue;
                }
                var resources = hatch.resources();
                if (resources.kind() != (output ? HatchKind.CHEMICAL_OUTPUT : HatchKind.CHEMICAL_INPUT)) {
                    throw new IllegalStateException("Stale chemical port role");
                }
                var lease = resources.chemicals().acquire(hatch.revision(), hatch.tankIndex());
                leases.add(chemicals.enlist(lease, ResourceStartLeases.ChemicalStartLease::resolve));
            }
        }

        @Override
        public void writeHatches() {
            int index = 0;
            for (var change : changes) {
                if (change.hatch().patternInput()) {
                    continue;
                }
                var lease = leases.get(index++);
                var amount = change.amount();
                boolean accepted = output ? lease.fillExact(amount) : lease.drainExact(amount);
                if (!accepted) {
                    throw new IllegalStateException("Chemical contents changed during transaction");
                }
            }
        }

        @Override
        public void resolve(boolean commit) {
            resources.resolve(commit);
        }

        @Override
        public void publish() {
            RecipeResourceTransaction.publishAll(
                    leases,
                    ResourceStartLeases.ChemicalStartLease::publish,
                    notification -> ModularMachine.LOGGER.warn("Committed chemical resource notification failed", notification));
        }
    }
}
