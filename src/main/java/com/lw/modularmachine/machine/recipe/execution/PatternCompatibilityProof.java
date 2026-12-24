package com.lw.modularmachine.machine.recipe.execution;

/** Internal detached declaration proof; a pending proof grants no inventory authority. */
public interface PatternCompatibilityProof {

    enum Status {
        MATCH,
        NO_MATCH,
        PENDING,
        UNSUPPORTED
    }

    Status status();

    /** Consume at most the caller's remaining work; never open a new budget. */
    int advance(int budget);

    /** Release a discarded detached proof; no issued delivery is cancelled. */
    default void close() {}

    static PatternCompatibilityProof terminal(Status status) {
        if (status == Status.PENDING) {
            throw new IllegalArgumentException("A terminal pattern proof cannot be pending");
        }
        return new PatternCompatibilityProof() {

            @Override
            public Status status() {
                return status;
            }

            @Override
            public int advance(int budget) {
                if (budget < 0) {
                    throw new IllegalArgumentException("Negative pattern proof budget");
                }
                return 0;
            }
        };
    }
}
