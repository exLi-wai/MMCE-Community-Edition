package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.machine.component.ResourceStartLeases;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;

import java.util.ArrayList;
import java.util.List;

/**
 * Internal long-energy output participant in the existing per-tick transaction.
 */
final class EnergyOutputTransactions {

    enum Status {
        READY,
        UNAVAILABLE,
        MISSING_HATCH,
        BLOCKED,
        STALE
    }

    record Credit(RecipeHatchSnapshot hatch, long amount) {}

    static final class Batch implements RecipeResourceParticipant {

        private final Status status;
        private final RecipeExecutionTicket ticket;
        private final List<Credit> credits;
        private final List<ResourceStartLeases.EnergyStartLease> leases = new ArrayList<>();
        private final RecipeResourceTransaction resources = new RecipeResourceTransaction();
        private final RecipeResourceTransaction.Phase outputs = resources.phase();

        Batch(Status status, RecipeExecutionTicket ticket, List<Credit> credits) {
            this.status = status;
            this.ticket = ticket;
            this.credits = List.copyOf(credits);
        }

        Status status() {
            return status;
        }

        boolean current(RecipeExecutionTicket inputs) {
            return status == Status.READY && (ticket == null || RecipeCommitGuard.validate(ticket)) && (inputs == null || inputs == ticket || RecipeCommitGuard.validate(inputs));
        }

        void reserve() {
            for (var credit : credits) {
                var lease = credit.hatch().resources().energyStorage().acquire(credit.hatch().revision());
                leases.add(outputs.enlist(lease, ResourceStartLeases.EnergyStartLease::resolve));
            }
        }

        void apply() {
            for (int index = 0; index < credits.size(); index++) {
                if (!leases.get(index).insertExact(credits.get(index).amount())) {
                    throw new IllegalStateException("Energy output capacity or throughput changed before commit");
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
                    ResourceStartLeases.EnergyStartLease::publish,
                    failed -> ModularMachine.LOGGER.warn("Committed recipe energy output notification failed", failed));
        }
    }

    private EnergyOutputTransactions() {}

    static Batch prepared(Status status, RecipeExecutionTicket ticket, List<Credit> credits) {
        return new Batch(status, ticket, credits);
    }
}
