package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.component.ResourceStartLeases;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Frozen item triggers share the owner's capture, sampling and allocation
 * allowance.
 */
public final class TriggeredItemExecution {

    record Debit(RecipeHatchSnapshot hatch, int slot, long amount) {}

    private TriggeredItemExecution() {}

    public static RecipeResourceExecution.TickResult prepare(StructureService.StructureSubject owner, List<FrozenRecipeRun> runs) {
        if (runs.isEmpty()) {
            return RecipeResourceExecution.TickResult.ready(PreparedRecipeResource.empty());
        }
        var ticket = RecipeExecutionTicket.captureTickItems(owner).orElse(null);
        if (ticket == null) {
            return RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.STALE);
        }
        return TickOutputWork.forOwner(owner).prepare(
                ticket.level().getGameTime(),
                TriggeredItemTickPlanning.class,
                RecipeResourceDefinitions.ITEM,
                runs.getFirst().runId(),
                previous -> previous.rebind(ticket, runs),
                () -> new TriggeredItemTickPlanning(ticket, runs));
    }

    static PreparedRecipeResource bind(RecipeExecutionTicket ticket, List<RecipeExecutionTicket> proofs, List<Debit> debits, ItemOutputLayout.Planning outputs) {
        var changes = inputChanges(debits);
        if (outputs != null) {
            for (var replacement : outputs.prepare(ticket).values()) {
                var hatch = replacement.hatch();
                if (changes.putIfAbsent(hatch.physicalIdentity(), new Change(hatch, replacement.items())) != null) {
                    throw new IllegalStateException("Triggered input and output share physical item storage");
                }
            }
        }
        return new Batch(ticket, proofs, debits, List.copyOf(changes.values()));
    }

    private static Map<Object, Change> inputChanges(List<Debit> debits) {
        var changes = new LinkedHashMap<Object, Change>();
        for (var debit : debits) {
            if (debit.hatch().patternInput()) {
                continue;
            }
            var change = changes.computeIfAbsent(
                    debit.hatch().physicalIdentity(),
                    ignored -> new Change(debit.hatch(), debit.hatch().copyItemContents()));
            var before = change.items().get(debit.slot());
            change.items().set(debit.slot(), before.copyWithCount(Math.toIntExact(before.getCount() - debit.amount())));
        }

        return changes;
    }

    private record Change(RecipeHatchSnapshot hatch, NonNullList<ItemStack> items) {}

    private static final class Batch implements PreparedRecipeResource.HatchBatch {

        private final RecipeExecutionTicket output;
        private final List<RecipeExecutionTicket> proofs;
        private final List<Debit> debits;
        private final List<Change> changes;
        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
        private final List<ResourceStartLeases.ItemStartLease> leases = new ArrayList<>();

        Batch(RecipeExecutionTicket output, List<RecipeExecutionTicket> proofs, List<Debit> debits, List<Change> changes) {
            this.output = output;
            this.proofs = List.copyOf(proofs);
            this.debits = List.copyOf(debits);
            this.changes = List.copyOf(changes);
        }

        @Override
        public boolean current() {
            return RecipeCommitGuard.validateViews(output, proofs);
        }

        @Override
        public void addPatterns(PatternInputTransaction patterns) {
            for (var debit : debits) {
                if (debit.hatch().patternInput()) {
                    patterns.consumeItem(debit.hatch(), debit.slot(), debit.amount());
                }
            }
        }

        @Override
        public void reserveHatches() {
            var phase = transaction.phase();
            for (var change : changes) {
                var lease = phase.enlist(
                        change.hatch().resources().items().acquire(change.hatch().revision()),
                        ResourceStartLeases.ItemStartLease::resolve);
                leases.add(lease);
            }
        }

        @Override
        public void writeHatches() {
            for (int index = 0; index < changes.size(); index++) {
                leases.get(index).replacePrepared(changes.get(index).items());
            }
        }

        @Override
        public void resolve(boolean commit) {
            transaction.resolve(commit);
        }

        @Override
        public void publish() {
            RecipeResourceTransaction.publishAll(
                    leases,
                    ResourceStartLeases.ItemStartLease::publish,
                    error -> ModularMachine.LOGGER.warn("Committed trigger item notification failed", error));
        }
    }
}
