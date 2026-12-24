package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;

/** A lost read proof is distinct from a matcher rejecting one candidate. */
public final class RecipeSearchInvalidation extends IllegalStateException {

    public enum Stage {
        BRANCH_PREPARATION,
        RESOURCE_BIND,
        SEARCH_CONTEXT,
        START_RESULT,
        REQUEST_PROOF
    }

    /** The exact search-owned proof that failed when no resource fence did. */
    public enum Cause {
        RESOURCE_PROOF,
        PRE_CHECK,
        TICKET_SEARCH_CONTEXT,
        CATALOG_PUBLICATION,
        FACTORY_SCOPE,
        INPUT_CALLBACK_EPOCH,
        CALLBACK_EPOCH,
        PREPARATION_EPOCH
    }

    private final Stage stage;
    private final Cause cause;
    private final RecipeExecutionTicket.Invalidation firstFence;

    public RecipeSearchInvalidation(Stage stage, RecipeExecutionTicket ticket) {
        this(stage, Cause.RESOURCE_PROOF, ticket);
    }

    public RecipeSearchInvalidation(Stage stage, Cause cause, RecipeExecutionTicket ticket) {
        this(stage, cause, ticket.preparationInvalidation().orElse(null), ticket.generation(), ticket.structureRevision());
    }

    public RecipeSearchInvalidation(Stage stage, Cause cause, RecipeExecutionTicket ticket, RecipeExecutionTicket.Invalidation firstFence) {
        this(stage, cause, firstFence, ticket.generation(), ticket.structureRevision());
    }

    private RecipeSearchInvalidation(Stage stage, Cause cause, RecipeExecutionTicket.Invalidation firstFence, long generation, long structureRevision) {
        super(
                "Recipe search invalidated: stage=" + stage + ", generation=" + generation + ", structureRevision=" + structureRevision + ", cause=" + cause + ", firstFence=" + firstFence);
        this.stage = stage;
        this.cause = cause;
        this.firstFence = firstFence;
    }

    public Stage stage() {
        return stage;
    }

    public RecipeExecutionTicket.Invalidation firstFence() {
        return firstFence;
    }

    public Cause cause() {
        return cause;
    }
}
