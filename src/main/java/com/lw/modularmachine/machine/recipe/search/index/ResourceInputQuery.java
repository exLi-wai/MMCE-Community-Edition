package com.lw.modularmachine.machine.recipe.search.index;

import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;

import java.util.BitSet;
import java.util.Set;

/**
 * One immutable necessary-condition query in its owning catalog's rank space.
 */
public interface ResourceInputQuery {

    enum Presence {
        PRESENT,
        ABSENT,
        UNKNOWN
    }

    /** Detached leaf observation; PENDING is represented only by !complete(). */
    interface LeafMatcher {

        int advance(int budget);

        boolean complete();

        Presence presence();
    }

    /** Null means this capture has no complete observation of the typed leaf. */
    default LeafMatcher leafMatcher(RecipeSearchCondition condition) {
        return null;
    }

    /** One rank's necessary-condition check, retained across owner budget visits. */
    interface RankMatcher {

        int advance(int budget);

        boolean complete();

        boolean matches();
    }

    interface CandidateRanks {

        int advance(int budget);

        boolean complete();

        int nextRank();
    }

    /** Returns null when the query has no bounded posting traversal. */
    default CandidateRanks candidateRanks(Set<String> allowedIds, int rankLimit) {
        return null;
    }

    default RankMatcher matcher(int rank) {
        return new RankMatcher() {

            private boolean complete;
            private boolean matches;

            @Override
            public int advance(int budget) {
                if (budget < 0) {
                    throw new IllegalArgumentException("Negative input-query budget");
                }
                if (complete || budget == 0) {
                    return 0;
                }
                matches = matchesRank(rank);
                complete = true;
                return 1;
            }

            @Override
            public boolean complete() {
                return complete;
            }

            @Override
            public boolean matches() {
                if (!complete) {
                    throw new IllegalStateException("Input query is still pending");
                }
                return matches;
            }
        };
    }

    boolean hasAnchors();

    int candidateCount();

    BitSet select(Set<String> allowedIds);

    void retainMatches(BitSet selected);

    default boolean matchesRank(int rank) {
        var single = new BitSet();
        single.set(rank);
        retainMatches(single);
        return single.get(rank);
    }
}
