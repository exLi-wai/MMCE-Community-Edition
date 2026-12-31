package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Detached resource planning sharing one round-robin allowance per controller
 * tick.
 */
public final class TickOutputWork {

    private static final int WORK = 64;
    private static final Map<StructureService.StructureSubject, TickOutputWork> OWNERS = new WeakHashMap<>();

    public interface Plan extends AutoCloseable {

        int advance(int budget);

        boolean pending();

        @Override
        default void close() {}
    }

    /**
     * Only this visit may use the caller's live ticket, even when another queued
     * plan throws.
     */
    public interface TicketPlan extends Plan {

        TickResult prepared();

        void detach();
    }

    private record Key(Class<? extends Plan> type, RecipeResourceType<?> resource, UUID run) {}

    private static final class Entry {

        Plan plan;
        long visited;
    }

    private static final class ResourceSequence {

        List<Integer> pending = List.of();
        long visited;
    }

    public record ResourceOrder(List<Integer> pending, List<Integer> remaining) {

        public ResourceOrder {
            pending = List.copyOf(pending);
            remaining = List.copyOf(remaining);
        }
    }

    private final Map<Key, Entry> plans = new HashMap<>();
    private final LinkedHashSet<Key> queue = new LinkedHashSet<>();
    private final Map<List<UUID>, ResourceSequence> resourceSequences = new HashMap<>();
    private long tick = Long.MIN_VALUE;
    private int remaining;

    public static TickOutputWork forOwner(StructureService.StructureSubject owner) {
        return OWNERS.computeIfAbsent(owner, ignored -> new TickOutputWork());
    }

    public static void beginTick(StructureService.StructureSubject owner, long tick, Supplier<Stream<UUID>> paidRuns) {
        var work = OWNERS.get(owner);
        if (work != null) {
            work.retainPaidRuns(tick, paidRuns);
            work.begin(tick);
            if (work.plans.isEmpty() && work.resourceSequences.isEmpty() && work.remaining == WORK) {
                OWNERS.remove(owner);
            }
        }
    }

    /**
     * Drop captured plans on an in-place load without replenishing this tick's
     * allowance.
     */
    public static void invalidate(StructureService.StructureSubject owner) {
        var work = OWNERS.get(owner);
        if (work != null) {
            work.close();
        }
    }

    public static void forget(StructureService.StructureSubject owner) {
        if (owner.structureLevel() instanceof ServerLevel level && level.getServer().isSameThread()) {
            var removed = OWNERS.remove(owner);
            if (removed != null) {
                removed.close();
            }
        }
    }

    /** Internal cross-package access for recipe orchestration. */
    public static void clear() {
        OWNERS.values().forEach(TickOutputWork::close);
        OWNERS.clear();
    }

    private void close() {
        plans.values().forEach(entry -> {
            if (entry.plan != null) {
                entry.plan.close();
            }
        });
        plans.clear();
        queue.clear();
        resourceSequences.clear();
    }

    void begin(long now) {
        if (now == tick) {
            return;
        }
        tick = now;
        remaining = WORK;
        resourceSequences.values().removeIf(sequence -> sequence.visited < now - 1);
    }

    int remainingWork() {
        return remaining;
    }

    public ResourceOrder resourceOrder(long now, List<UUID> runIds, List<Integer> canonical) {
        begin(now);
        var key = List.copyOf(runIds);
        var sequence = resourceSequences.computeIfAbsent(key, ignored -> new ResourceSequence());
        sequence.visited = now;
        var pending = sequence.pending.stream().filter(canonical::contains).distinct().toList();
        sequence.pending = pending;
        var pendingSet = new HashSet<>(pending);
        var remaining = canonical.stream().filter(token -> !pendingSet.contains(token)).toList();
        return new ResourceOrder(pending, remaining);
    }

    public void deferResourceOrder(long now, List<UUID> runIds, List<Integer> pending) {
        begin(now);
        var sequence = resourceSequences.computeIfAbsent(List.copyOf(runIds), ignored -> new ResourceSequence());
        sequence.pending = List.copyOf(pending);
        sequence.visited = now;
    }

    public void completeResourceOrder(List<UUID> runIds) {
        resourceSequences.remove(List.copyOf(runIds));
    }

    boolean hasPendingResources(List<FrozenRecipeRun> runs) {
        if (resourceSequences.isEmpty()) {
            return false;
        }
        var sequence = resourceSequences.get(runs.stream().map(FrozenRecipeRun::runId).toList());
        return sequence != null && !sequence.pending.isEmpty();
    }

    void retainPaidRuns(long now, Supplier<Stream<UUID>> paidRuns) {
        var absent = new HashSet<UUID>();
        for (var entry : plans.entrySet()) {
            if (entry.getValue().visited < now - 1) {
                absent.add(entry.getKey().run());
            }
        }
        if (absent.isEmpty()) {
            return;
        }
        // A skipped visit can mean PRE_TICK paused the batch. Consult the owner's
        // paid runs once for all skipped plans, stopping when each has been found.
        var runs = paidRuns.get().iterator();
        while (!absent.isEmpty() && runs.hasNext()) {
            absent.remove(runs.next());
        }
        if (!absent.isEmpty()) {
            plans.entrySet().removeIf(entry -> {
                if (absent.contains(entry.getKey().run())) {
                    if (entry.getValue().plan != null) {
                        entry.getValue().plan.close();
                    }
                    return true;
                }
                return false;
            });
            queue.removeIf(key -> absent.contains(key.run()));
        }
    }

    public <T extends Plan> T visit(long now, Class<T> type, UUID firstRun, Predicate<T> current, Supplier<T> create) {
        return visit(now, type, null, firstRun, current, create);
    }

    /**
     * Shared implementations still need separate continuations for each resource of
     * the same run.
     */
    public <T extends Plan> T visit(long now, Class<T> type, RecipeResourceType<?> resource, UUID firstRun, Predicate<T> current, Supplier<T> create) {
        var plan = select(now, type, resource, firstRun, current, create);
        advanceQueue();

        return plan;
    }

    public <T extends TicketPlan> TickResult prepare(long now, Class<T> type, RecipeResourceType<?> resource, UUID firstRun, Predicate<T> rebind, Supplier<T> create) {
        var plan = select(now, type, resource, firstRun, rebind, create);
        try {
            advanceQueue();
            return plan.prepared();
        } finally {
            plan.detach();
        }
    }

    private <T extends Plan> T select(long now, Class<T> type, RecipeResourceType<?> resource, UUID firstRun, Predicate<T> current, Supplier<T> create) {
        begin(now);
        var key = new Key(type, resource, firstRun);
        var entry = plans.computeIfAbsent(key, ignored -> new Entry());
        entry.visited = now;
        T plan = type.cast(entry.plan);
        if (plan == null || !current.test(plan)) {
            if (plan != null) {
                plan.close();
            }
            plan = create.get();
            entry.plan = plan;
            queue.add(key);
        }
        return plan;
    }

    private void advanceQueue() {
        // Only detached work is serviced here. Its owner checks the images again
        // before materializing changes.
        int count = queue.size();
        while (remaining > 0 && count-- > 0) {
            var next = queue.removeFirst();
            var nextPlan = plans.get(next).plan;
            try {
                if (nextPlan.pending()) {
                    remaining -= nextPlan.advance(remaining);
                    if (nextPlan.pending()) {
                        queue.add(next);
                    }
                }
            } catch (RuntimeException | Error failure) {
                // A failed advance cannot report how much of its allowance it spent.
                remaining = 0;
                // A dequeued plan cannot be resumed safely after a partial advance.
                plans.remove(next);
                try {
                    nextPlan.close();
                } catch (RuntimeException | Error cleanup) {
                    if (cleanup != failure) {
                        failure.addSuppressed(cleanup);
                    }
                }
                throw failure;
            }
        }
    }
}
