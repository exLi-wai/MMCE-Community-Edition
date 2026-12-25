package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedInputAllocation.Edge;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedInputAllocation.Node;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeExecution.ClaimKey;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeExecution.StockAddress;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class KeyedRequestAllocation {

    private enum Phase {
        CONNECT,
        ALLOCATE_OUTSTANDING,
        ENABLE_CONFIRMED,
        ALLOCATE_CONFIRMED,
        ENABLE_FALLBACK,
        ALLOCATE_FALLBACK,
        COLLECT_OUTSTANDING,
        COLLECT_CONFIRMED,
        COLLECT_FALLBACK
    }

    record Request(KeyedRecipeExecution.Hatch hatch, ResourceLocation key, long confirmed, long fallback, String selector) {}

    private Node source;
    private Node sink;
    private final List<Deficit> deficits = new ArrayList<>();
    private List<Map.Entry<ClaimKey, Long>> claims;
    private List<Edge> demands;
    private final Map<StockAddress, Edge> outstanding = new HashMap<>();
    private final Map<StockAddress, Supply> confirmedSupplies = new HashMap<>();
    private Iterator<Supply> enablingConfirmed;
    private final List<Edge> destinations = new ArrayList<>();
    private final List<Route> routes = new ArrayList<>();
    private final List<PendingRoute> pendingRoutes = new ArrayList<>();
    private final Map<StockAddress, Long> pendingTotals = new HashMap<>();
    private final Map<ClaimKey, Map<StockAddress, Long>> pendingClaims = new HashMap<>();
    private final List<Request> requests = new ArrayList<>();
    private Phase phase = Phase.CONNECT;
    private int deficitCursor;
    private int hatchCursor;
    private int supplyCursor;
    private int unsatisfied;
    private boolean hasConfirmed;
    private boolean hasOutstanding;
    private boolean hasFallback;
    private Map<Node, Path> visited;
    private ArrayDeque<Node> pending;
    private Set<Node> queued;
    private Iterator<Edge> neighbors = Collections.emptyIterator();
    private Node visiting;
    private Edge augment;
    private long increase;

    void connectInputs(Node source, Node sink, List<Map.Entry<ClaimKey, Long>> claims, List<Edge> demands) {
        this.source = source;
        this.sink = sink;
        this.claims = claims;
        this.demands = demands;
    }

    List<Request> requests() {
        return requests;
    }

    long pendingTotal(StockAddress address) {
        return pendingTotals.getOrDefault(address, 0L);
    }

    long pendingClaim(ClaimKey claim, StockAddress address) {
        return pendingClaims.getOrDefault(claim, Map.of()).getOrDefault(address, 0L);
    }

    Map<StockAddress, Long> pendingClaims(ClaimKey claim) {
        return pendingClaims.getOrDefault(claim, Map.of());
    }

    Status step(List<KeyedRecipeExecution.Hatch> hatches) {
        if (hatches.isEmpty()) {
            return Status.REJECTED;
        }
        return switch (phase) {
            case CONNECT -> connect(hatches);
            case ALLOCATE_OUTSTANDING, ALLOCATE_CONFIRMED, ALLOCATE_FALLBACK -> augment();
            case ENABLE_CONFIRMED -> enableConfirmed();
            case ENABLE_FALLBACK -> enableFallback();
            case COLLECT_OUTSTANDING -> collectOutstanding();
            case COLLECT_CONFIRMED, COLLECT_FALLBACK -> collectRequests();
        };
    }

    private Status connect(List<KeyedRecipeExecution.Hatch> hatches) {
        if (deficits.size() == deficitCursor) {
            var claim = claims.get(deficitCursor);
            deficits.add(
                    new Deficit(
                            claim.getKey().resource(),
                            demands.get(deficitCursor),
                            claim.getKey().selector(),
                            claim.getValue()));
            return Status.PENDING;
        }
        var deficit = deficits.get(deficitCursor);
        var hatch = hatches.get(hatchCursor);
        if (deficitCursor == 0) {
            destinations.add(new Node().connect(sink, hatch.resource().requestSpace()));
        }
        boolean matches = hatch.selectors().contains(deficit.selector());
        if (matches) {
            var pending = outstanding.computeIfAbsent(
                    new StockAddress(hatch, deficit.key()),
                    ignored -> new Node().connect(sink, Math.max(0, hatch.resource().outstandingRequest(deficit.key(), null))));
            if (pending.room > 0) {
                var route = deficit.edge().target.connect(pending.reverse.target, deficit.amount());
                pendingRoutes.add(
                        new PendingRoute(
                                new ClaimKey(deficit.key(), deficit.selector()),
                                new StockAddress(hatch, deficit.key()),
                                route));
                hasOutstanding = true;
            }
        }
        var destination = destinations.get(hatchCursor);
        long limit = Math.min(deficit.amount(), destination.room);
        if (matches && limit > 0 && hatch.resource().canRequest(deficit.key())) {
            var from = deficit.edge().target;
            var to = destination.reverse.target;
            var supply = confirmedSupplies.computeIfAbsent(
                    new StockAddress(hatch, deficit.key()),
                    ignored -> new Supply(
                            new Node().connect(to, 0),
                            Math.clamp(hatch.resource().requestSupply(deficit.key(), destination.room), 0, destination.room)));
            Edge confirmed = supply.limit() == 0 ? null : from.connect(supply.edge().reverse.target, limit);
            Edge fallback = from.connect(to, 0, 1);
            routes.add(new Route(hatch, deficit.key(), confirmed, fallback, limit, deficit.selector()));
            hasConfirmed |= supply.limit() > 0;
            hasFallback = true;
        }
        if (++hatchCursor == hatches.size()) {
            hatchCursor = 0;
            if (deficit.edge().room > 0) {
                unsatisfied++;
            }
            if (++deficitCursor == claims.size()) {
                if ((!hasOutstanding && !hasConfirmed && !hasFallback) || unsatisfied == 0) {
                    return Status.REJECTED;
                }
                if (hasOutstanding) {
                    phase = Phase.ALLOCATE_OUTSTANDING;
                    beginPath();
                } else {
                    phase = Phase.ENABLE_CONFIRMED;
                }
            }
        }
        return Status.PENDING;
    }

    private void beginPath() {
        visited = new HashMap<>();
        visited.put(source, new Path(null, Long.MAX_VALUE, 0));
        pending = new ArrayDeque<>();
        pending.add(source);
        queued = new HashSet<>();
        queued.add(source);
        neighbors = Collections.emptyIterator();
    }

    private Status augment() {
        if (augment != null) {
            var previous = augment.reverse.target;
            augment.room -= increase;
            augment.reverse.room += increase;
            if (previous == source && augment.room == 0) {
                unsatisfied--;
                if (unsatisfied == 0) {
                    phase = Phase.COLLECT_OUTSTANDING;
                    supplyCursor = 0;
                    return Status.PENDING;
                }
            }
            augment = visited.get(previous).edge();
            if (augment == null) {
                beginPath();
            }
        } else if (neighbors.hasNext()) {
            var edge = neighbors.next();
            var path = visited.get(visiting);
            int cost = path.cost() + edge.cost;
            var previous = visited.get(edge.target);
            if (edge.room > 0 && edge.target != source && (previous == null || cost < previous.cost())) {
                long amount = Math.min(edge.room, path.amount());
                visited.put(edge.target, new Path(edge, amount, cost));
                if (edge.target == sink && phase != Phase.ALLOCATE_FALLBACK) {
                    augment = edge;
                    increase = amount;
                } else if (edge.target != sink && queued.add(edge.target)) {
                    pending.add(edge.target);
                }
            }
        } else {
            visiting = pending.poll();
            if (visiting == null) {
                var path = visited.get(sink);
                if (path != null) {
                    augment = path.edge();
                    increase = path.amount();
                } else if (phase == Phase.ALLOCATE_OUTSTANDING) {
                    phase = Phase.ENABLE_CONFIRMED;
                } else if (phase == Phase.ALLOCATE_CONFIRMED && hasFallback) {
                    phase = Phase.ENABLE_FALLBACK;
                } else {
                    return Status.REJECTED;
                }
            } else {
                queued.remove(visiting);
                neighbors = visiting.edges.iterator();
            }
        }
        return Status.PENDING;
    }

    private Status collectOutstanding() {
        if (supplyCursor < pendingRoutes.size()) {
            var route = pendingRoutes.get(supplyCursor++);
            long amount = route.edge().reverse.room;
            if (amount > 0) {
                pendingTotals.merge(route.address(), amount, Math::addExact);
                pendingClaims.computeIfAbsent(route.claim(), ignored -> new HashMap<>())
                        .merge(route.address(), amount, Math::addExact);
            }
        } else {
            phase = Phase.COLLECT_CONFIRMED;
            supplyCursor = 0;
        }
        return Status.PENDING;
    }

    private Status enableConfirmed() {
        if (enablingConfirmed == null) {
            enablingConfirmed = confirmedSupplies.values().iterator();
        }
        if (enablingConfirmed.hasNext()) {
            var supply = enablingConfirmed.next();
            supply.edge().room = supply.limit();
        } else {
            enablingConfirmed = null;
            supplyCursor = 0;
            if (hasConfirmed) {
                phase = Phase.ALLOCATE_CONFIRMED;
                beginPath();
            } else {
                phase = Phase.ENABLE_FALLBACK;
            }
        }
        return Status.PENDING;
    }

    private Status enableFallback() {
        if (supplyCursor < routes.size()) {
            var route = routes.get(supplyCursor++);
            if (route.fallback != null) {
                // Every unconfirmed unit costs one. Reverse edges undo that cost when
                // a later assignment can use confirmed supply at another hatch.
                route.fallback.room = route.fallbackLimit;
            }
        } else {
            phase = Phase.ALLOCATE_FALLBACK;
            supplyCursor = 0;
            beginPath();
        }
        return Status.PENDING;
    }

    private Status collectRequests() {
        if (supplyCursor == routes.size()) {
            if (phase == Phase.COLLECT_FALLBACK || !hasFallback) {
                return requests.isEmpty() ? Status.REJECTED : Status.READY;
            }
            phase = Phase.COLLECT_FALLBACK;
            supplyCursor = 0;
            return Status.PENDING;
        }
        var route = routes.get(supplyCursor++);
        long confirmed = route.confirmed == null ? 0 : route.confirmed.reverse.room;
        long fallback = route.fallback == null ? 0 : route.fallback.reverse.room;
        // Recheck fully covered sources first so a shrinking deficit cannot spend
        // its last units on a fallback hint while confirmed supply is still pending.
        boolean publishInThisPass = phase == Phase.COLLECT_CONFIRMED ? fallback == 0 : fallback > 0;
        if ((confirmed > 0 || fallback > 0) && publishInThisPass) {
            requests.add(new Request(route.hatch, route.key, confirmed, fallback, route.selector));
        }
        return Status.PENDING;
    }

    private record Deficit(ResourceLocation key, Edge edge, String selector, long amount) {}

    private record Route(
                         KeyedRecipeExecution.Hatch hatch,
                         ResourceLocation key,
                         Edge confirmed,
                         Edge fallback,
                         long fallbackLimit,
                         String selector) {}

    private record Supply(Edge edge, long limit) {}

    private record PendingRoute(ClaimKey claim, StockAddress address, Edge edge) {}

    private record Path(Edge edge, long amount, int cost) {}
}
