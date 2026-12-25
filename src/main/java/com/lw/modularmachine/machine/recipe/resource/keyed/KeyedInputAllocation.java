package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeExecution.ClaimKey;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeExecution.Hatch;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeExecution.StockAddress;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Input selection only; capture, graph visits and result collection each
 * consume owner work.
 */
final class KeyedInputAllocation {

    record Capacity(long amount, long total) {}

    private enum Phase {
        CONNECT,
        SEARCH,
        REPLENISH,
        COLLECT_STOCK,
        COLLECT_DEFICITS
    }

    private final List<Map.Entry<ClaimKey, Long>> claims;
    private final Node source = new Node();
    private final Node sink = new Node();
    private final List<Edge> demands = new ArrayList<>();
    private final List<List<Edge>> stockRoutes = new ArrayList<>();
    private final Map<Hatch, Node> destinations = new HashMap<>();
    private final Map<StockAddress, Edge> stocks = new LinkedHashMap<>();
    private final Map<StockAddress, Long> changes = new LinkedHashMap<>();
    private final Map<Hatch, Long> reservations = new HashMap<>();
    private final Map<ClaimKey, Long> deficits = new LinkedHashMap<>();
    private Phase phase = Phase.CONNECT;
    private int claimCursor;
    private int hatchCursor;
    private int unsatisfied;
    private Iterator<ResourceLocation> keys;
    private Map<Node, Path> visited;
    private ArrayDeque<Node> pending;
    private Iterator<Edge> neighbors = Collections.emptyIterator();
    private Node visiting;
    private Edge augment;
    private long increase;
    private Iterator<Map.Entry<StockAddress, Edge>> collecting;
    private Iterator<Edge> collectingClaim;
    private long missing;
    private KeyedRequestAllocation replenishment;

    KeyedInputAllocation(List<Map.Entry<ClaimKey, Long>> claims) {
        this.claims = claims;
    }

    Map<StockAddress, Long> changes() {
        return changes;
    }

    Map<Hatch, Long> reservations() {
        return reservations;
    }

    Map<ClaimKey, Long> deficits() {
        return deficits;
    }

    Status step(List<Hatch> hatches, BiFunction<Hatch, ResourceLocation, Capacity> capture, KeyedRequestAllocation replenishment) {
        this.replenishment = replenishment;
        return switch (phase) {
            case CONNECT -> connect(hatches, capture);
            case SEARCH -> search();
            case REPLENISH -> replenish(hatches);
            case COLLECT_STOCK -> collectStock();
            case COLLECT_DEFICITS -> collectDeficits();
        };
    }

    private Status connect(List<Hatch> hatches, BiFunction<Hatch, ResourceLocation, Capacity> capture) {
        if (claimCursor == claims.size()) {
            phase = Phase.SEARCH;
            beginPath();
            return Status.PENDING;
        }
        var claim = claims.get(claimCursor);
        if (demands.size() == claimCursor) {
            demands.add(source.connect(new Node(), claim.getValue()));
            stockRoutes.add(new ArrayList<>());
            unsatisfied++;
            return Status.PENDING;
        }
        if (hatchCursor == hatches.size()) {
            hatchCursor = 0;
            claimCursor++;
            return Status.PENDING;
        }
        var hatch = hatches.get(hatchCursor);
        if (!hatch.selectors().contains(claim.getKey().selector())) {
            hatchCursor++;
            return Status.PENDING;
        }
        if (keys == null) {
            keys = hatch.resource().inputKeys(claim.getKey().resource()).iterator();
        }
        if (keys.hasNext()) {
            var key = keys.next();
            var address = new StockAddress(hatch, key);
            var stock = stocks.get(address);
            if (stock == null) {
                var capacity = capture.apply(hatch, key);
                var destination = destinations.computeIfAbsent(hatch, value -> {
                    var node = new Node();
                    node.connect(sink, capacity.total());
                    return node;
                });
                stock = new Node().connect(destination, capacity.amount());
                stocks.put(address, stock);
            }
            if (stock.room > 0) {
                stockRoutes.get(claimCursor)
                        .add(demands.get(claimCursor).target.connect(stock.reverse.target, claim.getValue()));
            }
        }
        if (!keys.hasNext()) {
            keys = null;
            hatchCursor++;
        }
        return Status.PENDING;
    }

    private void beginPath() {
        visited = new HashMap<>();
        visited.put(source, new Path(null, Long.MAX_VALUE));
        pending = new ArrayDeque<>();
        pending.add(source);
        neighbors = Collections.emptyIterator();
    }

    private Status search() {
        if (augment != null) {
            var previous = augment.reverse.target;
            augment.room -= increase;
            augment.reverse.room += increase;
            if (previous == source && augment.room == 0 && --unsatisfied == 0) {
                beginCollection();
                return Status.PENDING;
            }
            augment = visited.get(previous).edge();
            if (augment == null) {
                beginPath();
            }
        } else if (neighbors.hasNext()) {
            var edge = neighbors.next();
            if (edge.room > 0 && !visited.containsKey(edge.target)) {
                long amount = Math.min(edge.room, visited.get(visiting).amount());
                visited.put(edge.target, new Path(edge, amount));
                if (edge.target == sink) {
                    augment = edge;
                    increase = amount;
                } else {
                    pending.add(edge.target);
                }
            }
        } else {
            visiting = pending.poll();
            if (visiting == null) {
                if (replenishment == null) {
                    beginCollection();
                } else {
                    replenishment.connectInputs(source, sink, claims, demands);
                    phase = Phase.REPLENISH;
                }
            } else {
                neighbors = visiting.edges.iterator();
            }
        }
        return Status.PENDING;
    }

    private Status replenish(List<Hatch> hatches) {
        var status = replenishment.step(hatches);
        if (status == Status.READY) {
            beginCollection();
            return Status.PENDING;
        }
        return status;
    }

    private void beginCollection() {
        phase = Phase.COLLECT_STOCK;
        collecting = stocks.entrySet().iterator();
    }

    private Status collectStock() {
        if (collecting.hasNext()) {
            var stock = collecting.next();
            long selected = stock.getValue().reverse.room;
            if (selected > 0) {
                changes.put(stock.getKey(), -selected);
                reservations.merge(stock.getKey().hatch(), selected, Math::addExact);
            }
        } else {
            phase = Phase.COLLECT_DEFICITS;
            claimCursor = 0;
        }
        return Status.PENDING;
    }

    private Status collectDeficits() {
        if (claimCursor == claims.size()) {
            return Status.READY;
        }
        if (collectingClaim == null) {
            collectingClaim = stockRoutes.get(claimCursor).iterator();
            missing = claims.get(claimCursor).getValue();
        }
        if (collectingClaim.hasNext()) {
            missing -= collectingClaim.next().reverse.room;
            return Status.PENDING;
        }
        if (missing > 0) {
            deficits.merge(claims.get(claimCursor).getKey(), missing, Math::addExact);
        }
        claimCursor++;
        collectingClaim = null;
        return Status.PENDING;
    }

    private record Path(Edge edge, long amount) {}

    static final class Node {

        final List<Edge> edges = new ArrayList<>();

        Edge connect(Node target, long room) {
            return connect(target, room, 0);
        }

        Edge connect(Node target, long room, int cost) {
            var forward = new Edge(target, room, cost);
            var reverse = new Edge(this, 0, -cost);
            forward.reverse = reverse;
            reverse.reverse = forward;
            edges.add(forward);
            target.edges.add(reverse);
            return forward;
        }
    }

    static final class Edge {

        final Node target;
        final int cost;
        long room;
        Edge reverse;

        private Edge(Node target, long room, int cost) {
            this.target = target;
            this.room = room;
            this.cost = cost;
        }
    }
}
