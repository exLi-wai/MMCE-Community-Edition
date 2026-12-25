package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery.LeafMatcher;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery.Presence;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Catalog-owned positive boolean proofs; captures only supply detached leaf
 * observations.
 */
final class RecipeBooleanNecessaryConditions {

    private final List<List<RecipeSearchCondition>> roots;
    private final Map<ResourceType, List<RecipeSearchCondition>> leaves;
    private final List<Set<ResourceType>> resourcesByRank;
    private final boolean active;

    RecipeBooleanNecessaryConditions(List<List<RecipeSearchBinding>> bindings) {
        var compiled = new ArrayList<List<RecipeSearchCondition>>(bindings.size());
        var collected = new HashMap<ResourceType, List<RecipeSearchCondition>>();
        var rankResources = new ArrayList<Set<ResourceType>>(bindings.size());
        var seen = Collections.newSetFromMap(new IdentityHashMap<RecipeSearchCondition, Boolean>());
        boolean any = false;
        for (var recipe : bindings) {
            var retained = new ArrayList<RecipeSearchCondition>();
            var usedResources = new HashSet<ResourceType>();
            for (var binding : recipe) {
                var pending = new ArrayDeque<RecipeSearchCondition>();
                var visited = new ArrayList<RecipeSearchCondition>();
                boolean disjunction = false;
                pending.push(binding.condition());
                while (!pending.isEmpty()) {
                    var condition = pending.pop();
                    visited.add(condition);
                    if (condition instanceof RecipeSearchCondition.All all) {
                        all.conditions().forEach(pending::push);
                    } else if (condition instanceof RecipeSearchCondition.Any group) {
                        disjunction = true;
                        group.conditions().forEach(pending::push);
                    }
                }
                if (!disjunction) {
                    // Pure conjunctions are already exact in the existing resource
                    // projections; avoid repeating every native input proof per rank.
                    continue;
                }
                retained.add(binding.condition());
                for (var condition : visited) {
                    var resource = resource(condition);
                    if (resource != null) {
                        usedResources.add(resource);
                        if (seen.add(condition)) {
                            collected.computeIfAbsent(resource, ignored -> new ArrayList<>()).add(condition);
                        }
                    }
                }
            }
            any |= !retained.isEmpty();
            compiled.add(List.copyOf(retained));
            rankResources.add(Set.copyOf(usedResources));
        }
        roots = List.copyOf(compiled);
        resourcesByRank = List.copyOf(rankResources);
        var frozen = new HashMap<ResourceType, List<RecipeSearchCondition>>();
        collected.forEach((resource, conditions) -> frozen.put(resource, List.copyOf(conditions)));
        leaves = Map.copyOf(frozen);
        active = any;
    }

    List<RecipeSearchCondition> leaves(ResourceType resource) {
        return leaves.getOrDefault(resource, List.of());
    }

    boolean active() {
        return active;
    }

    boolean uses(int rank, ResourceType resource) {
        return resourcesByRank.get(rank).contains(resource);
    }

    BitSet ranksUsing(ResourceType resource) {
        var ranks = new BitSet(resourcesByRank.size());
        for (int rank = 0; rank < resourcesByRank.size(); rank++) {
            if (resourcesByRank.get(rank).contains(resource)) {
                ranks.set(rank);
            }
        }
        return ranks;
    }

    ResourceInputQuery bind(List<ResourceInputQuery> captured) {
        var queries = List.copyOf(captured);
        return new ResourceInputQuery() {

            @Override
            public boolean hasAnchors() {
                return active;
            }

            @Override
            public int candidateCount() {
                return roots.size();
            }

            @Override
            public BitSet select(Set<String> allowedIds) {
                throw new UnsupportedOperationException("Boolean proofs use the catalog's budgeted rank query");
            }

            @Override
            public void retainMatches(BitSet selected) {
                for (int rank = selected.nextSetBit(0); rank >= 0; rank = selected.nextSetBit(rank + 1)) {
                    if (!matchesRank(rank)) {
                        selected.clear(rank);
                    }
                }
            }

            @Override
            public boolean matchesRank(int rank) {
                var matcher = matcher(rank);
                matcher.advance(Integer.MAX_VALUE);
                return matcher.matches();
            }

            @Override
            public RankMatcher matcher(int rank) {
                return new Cursor(roots.get(rank), queries);
            }
        };
    }

    private static ResourceType resource(RecipeSearchCondition condition) {
        return switch (condition) {
            case RecipeSearchCondition.Item ignored -> ResourceType.ITEM;
            case RecipeSearchCondition.Fluid ignored -> ResourceType.FLUID;
            case RecipeSearchCondition.Chemical ignored -> ResourceType.CHEMICAL;
            case RecipeSearchCondition.EnergyPort ignored -> ResourceType.ENERGY;
            case RecipeSearchCondition.All ignored -> null;
            case RecipeSearchCondition.Any ignored -> null;
            case RecipeSearchCondition.Unsupported ignored -> null;
        };
    }

    private static final class Frame {

        final RecipeSearchCondition condition;
        final List<RecipeSearchCondition> children;
        final boolean conjunction;
        Presence value;
        int child;
        int query;
        LeafMatcher leaf;
        boolean observed;

        Frame(RecipeSearchCondition condition) {
            this.condition = condition;
            conjunction = condition instanceof RecipeSearchCondition.All;
            children = condition instanceof RecipeSearchCondition.All all ? all
                    .conditions() : condition instanceof RecipeSearchCondition.Any any ? any.conditions() : null;
            value = conjunction ? Presence.PRESENT : Presence.ABSENT;
        }

        void accept(Presence next) {
            if (conjunction) {
                if (value == Presence.ABSENT || next == Presence.ABSENT) {
                    value = Presence.ABSENT;
                } else if (value == Presence.UNKNOWN || next == Presence.UNKNOWN) {
                    value = Presence.UNKNOWN;
                } else {
                    value = Presence.PRESENT;
                }
            } else {
                if (value == Presence.PRESENT || next == Presence.PRESENT) {
                    value = Presence.PRESENT;
                } else if (value == Presence.UNKNOWN || next == Presence.UNKNOWN) {
                    value = Presence.UNKNOWN;
                } else {
                    value = Presence.ABSENT;
                }
            }
        }
    }

    private static final class Cursor implements ResourceInputQuery.RankMatcher {

        private final List<RecipeSearchCondition> roots;
        private final List<ResourceInputQuery> queries;
        private final ArrayDeque<Frame> stack = new ArrayDeque<>();
        private int root;
        private boolean complete;
        private boolean matches = true;

        Cursor(List<RecipeSearchCondition> roots, List<ResourceInputQuery> queries) {
            this.roots = roots;
            this.queries = queries;
            complete = roots.isEmpty();
        }

        @Override
        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative boolean necessary-condition budget");
            }
            int used = 0;
            while (!complete && used < budget) {
                if (stack.isEmpty()) {
                    stack.push(new Frame(roots.get(root++)));
                    used++;
                    continue;
                }
                var frame = stack.peek();
                if (frame.children != null) {
                    if (frame.child == frame.children.size() || frame.conjunction && frame.value == Presence.ABSENT || !frame.conjunction && frame.value == Presence.PRESENT) {
                        finish(frame.value);
                    } else {
                        stack.push(new Frame(frame.children.get(frame.child++)));
                    }
                    used++;
                } else if (frame.condition instanceof RecipeSearchCondition.Unsupported) {
                    finish(Presence.UNKNOWN);
                    used++;
                } else if (frame.observed) {
                    finish(frame.value);
                    used++;
                } else if (frame.leaf != null) {
                    used += frame.leaf.advance(budget - used);
                    if (frame.leaf.complete()) {
                        frame.value = frame.leaf.presence();
                        frame.observed = true;
                    } else {
                        break;
                    }
                } else if (frame.query < queries.size()) {
                    frame.leaf = queries.get(frame.query++).leafMatcher(frame.condition);
                    used++;
                } else {
                    frame.value = Presence.UNKNOWN;
                    frame.observed = true;
                    used++;
                }
            }
            return used;
        }

        private void finish(Presence value) {
            stack.pop();
            if (!stack.isEmpty()) {
                stack.peek().accept(value);
            } else if (value == Presence.ABSENT) {
                complete = true;
                matches = false;
            } else if (root == roots.size()) {
                complete = true;
            }
        }

        @Override
        public boolean complete() {
            return complete;
        }

        @Override
        public boolean matches() {
            if (!complete) {
                throw new IllegalStateException("Boolean necessary-condition query is still pending");
            }
            return matches;
        }
    }
}
