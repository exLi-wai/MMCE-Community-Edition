package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.CandidateRecipeResource;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/** Aggregates a paid phase over distinct compatible local buffers. */
public final class BufferedRecipeExecution<D> {

    private final RecipeResourceType<D> type;
    private final Supplier<Set<? extends Block>> blocks;
    private final ToLongFunction<D> quantity;
    private final Function<D, List<Amount>> inputRows;
    private final Function<D, List<Amount>> outputRows;
    private final LongPredicate supported;
    private final Supplier<Set<? extends Block>> outputs;
    private final ToLongFunction<D> outputQuantity;

    public BufferedRecipeExecution(RecipeResourceType<D> type, Supplier<Set<? extends Block>> blocks, ToLongFunction<D> quantity, LongPredicate supported, Function<D, List<Amount>> inputRows) {
        this(type, blocks, quantity, supported, Set::of, ignored -> 0, inputRows, ignored -> List.of());
    }

    public BufferedRecipeExecution(RecipeResourceType<D> type, Supplier<Set<? extends Block>> blocks, ToLongFunction<D> quantity, LongPredicate supported, Supplier<Set<? extends Block>> outputs, ToLongFunction<D> outputQuantity, Function<D, List<Amount>> inputRows, Function<D, List<Amount>> outputRows) {
        this.type = type;
        this.blocks = blocks;
        this.quantity = quantity;
        this.supported = supported;
        this.outputs = outputs;
        this.outputQuantity = outputQuantity;
        this.inputRows = inputRows;
        this.outputRows = outputRows;
    }

    public RecipeResourceType<D> type() {
        return type;
    }

    public void register(Mods dependency, LongFunction<D> frozenData) {
        register(
                dependency,
                (data, instances) -> frozenData.apply(Math.multiplyExact(quantity.applyAsLong(data), instances)));
    }

    public void register(Mods dependency, RecipeResourceExecution.Freeze<D> freeze) {
        RecipeResourceExecutionRegistry.registerPlannedStart(
                type,
                input -> new RowsPlan(
                        input.ticket(),
                        List.of(input.data()).iterator(),
                        outputRows,
                        input.instances(),
                        Flow.OUTPUT),
                this::prepareStart,
                BufferedTickPlanning.tick(type, blocks, outputs),
                this::prepareFinish,
                freeze,
                (data, registries) -> {
                    if (!dependency.isLoaded()) {
                        throw new IllegalArgumentException(type.id() + " requires " + dependency.modid);
                    }
                });
    }

    private RecipeResourceExecution.Preparation prepareStart(RecipeExecutionTicket ticket, List<D> inputs) {
        return new RowsPlan(ticket, inputs.iterator(), inputRows, 1, Flow.INPUT);
    }

    private RecipeResourceExecution.Output prepareFinish(RecipeExecutionTicket ticket, List<RecipeResourceExecution.Run<D>> runs) {
        return new RowsPlan(
                ticket,
                runs.stream().map(RecipeResourceExecution.Run::data).iterator(),
                outputRows,
                1,
                Flow.OUTPUT);
    }

    public RecipeSearchResource search(RecipeCatalog catalog) {
        return CandidateRecipeResource.planned(
                catalog,
                type,
                data -> quantity.applyAsLong(data) != 0,
                RecipeResourceExecution.Output.class,
                this::inputs,
                this::outputs);
    }

    public RecipeResourceExecution.Output inputs(RecipeExecutionTicket ticket, D data) {
        return new RowsPlan(ticket, List.of(data).iterator(), inputRows, 1, Flow.INPUT);
    }

    public RecipeResourcePlanning outputs(RecipeExecutionTicket ticket, D data) {
        return new RowsPlan(ticket, List.of(data).iterator(), outputRows, 1, Flow.OUTPUT);
    }

    private final class RowsPlan implements RecipeResourceExecution.Output {

        private final RecipeExecutionTicket source;
        private final Iterator<D> declarations;
        private final Function<D, List<Amount>> rows;
        private final int instances;
        private final Flow flow;
        private final Map<String, Long> totals = new TreeMap<>();
        private final List<SelectionPlan> plans = new ArrayList<>();
        private Iterator<Amount> row = Collections.emptyIterator();
        private Iterator<Map.Entry<String, Long>> groups;
        private SelectionPlan active;
        private Status status = Status.PENDING;

        RowsPlan(RecipeExecutionTicket source, Iterator<D> declarations, Function<D, List<Amount>> rows, int instances, Flow flow) {
            this.source = source;
            this.declarations = declarations;
            this.rows = rows;
            this.instances = instances;
            this.flow = flow;
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            source.requireServerThread();
            if (budget < 0) {
                throw new IllegalArgumentException("Negative scalar row budget");
            }
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                if (groups == null) {
                    used++;
                    if (row.hasNext()) {
                        var value = row.next();
                        try {
                            totals.merge(value.selector(), Math.multiplyExact(value.amount(), instances), Math::addExact);
                        } catch (ArithmeticException overflow) {
                            status = Status.REJECTED;
                        }
                    } else if (declarations.hasNext()) {
                        row = rows.apply(declarations.next()).iterator();
                    } else {
                        groups = totals.entrySet().iterator();
                    }
                } else if (active != null) {
                    var progress = active.advance(budget - used);
                    used += progress.workUsed();
                    if (progress.status() == Status.REJECTED) {
                        status = Status.REJECTED;
                    } else if (progress.status() == Status.READY) {
                        active = null;
                    }
                } else if (groups.hasNext()) {
                    var group = groups.next();
                    used++;
                    active = new SelectionPlan(source, group.getValue(), group.getKey(), flow);
                    plans.add(active);
                } else {
                    used++;
                    status = Status.READY;
                }
            }
            return new Progress(status, used);
        }

        @Override
        public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
            if (status != Status.READY) {
                return null;
            }
            var participants = new ArrayList<PreparedRecipeResource>();
            for (var plan : plans) {
                var participant = plan.prepared(ticket);
                if (participant == null) {
                    participants.forEach(value -> value.resolve(false));
                    return null;
                }
                participants.add(participant);
            }
            return combine(participants);
        }

        @Override
        public boolean searchCurrent(RecipeExecutionTicket ticket) {
            return status == Status.READY && plans.stream().allMatch(plan -> plan.searchCurrent(ticket));
        }

        @Override
        public void close() {
            plans.forEach(SelectionPlan::close);
            plans.clear();
            status = Status.REJECTED;
        }
    }

    static PreparedRecipeResource combine(List<PreparedRecipeResource> participants) {
        return new PreparedRecipeResource() {

            private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
            {
                var phase = transaction.phase();
                participants.forEach(phase::enlist);
            }

            @Override
            public boolean current() {
                return participants.stream().allMatch(PreparedRecipeResource::current);
            }

            @Override
            public void acquire() {
                participants.forEach(PreparedRecipeResource::acquire);
            }

            @Override
            public void resolve(boolean commit) {
                transaction.resolve(commit);
            }

            @Override
            public void publish() {
                participants.forEach(PreparedRecipeResource::publish);
            }
        };
    }

    private enum Flow {

        INPUT,
        OUTPUT;

        private long available(RecipeBufferComponent buffer) {
            return this == INPUT ? buffer.available() : buffer.space();
        }

        private boolean apply(LongEnergyBuffer.Lease lease, long amount) {
            return this == INPUT ? lease.extractExact(amount) : lease.insertExact(amount);
        }
    }

    private record Change(Hatch hatch, long amount) {}

    private record Hatch(
                         ServerLevel level,
                         LevelChunk chunk,
                         BlockPos position,
                         Block block,
                         RecipeBufferComponent buffer) {

        private boolean current() {
            var loaded = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            return loaded == chunk && chunk.getBlockState(position).is(block) && chunk.getBlockEntity(position) == buffer.owner() && !buffer.owner().isRemoved() && buffer.owner().getLevel() == level;
        }
    }

    private record Recovery(long tick, Runnable recover) implements Comparable<Recovery> {

        @Override
        public int compareTo(Recovery other) {
            return Long.compare(tick, other.tick);
        }
    }

    private final class SelectionPlan implements RecipeResourceExecution.Output {

        private final RecipeExecutionTicket source;
        private final String selector;
        private final Flow flow;
        private final List<Change> changes = new ArrayList<>();
        private final List<Observation> observations = new ArrayList<>();
        private final ArrayDeque<Observation> dirty = new ArrayDeque<>();
        private final PriorityQueue<Recovery> recoveries = new PriorityQueue<>();
        private final Set<RecipeBufferComponent> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
        private Status status = Status.PENDING;
        private Iterator<? extends Block> blockTypes;
        private Iterator<Optional<BlockPos>> positions = Collections.emptyIterator();
        private Block block;
        private long remaining;
        private long demand;
        private BigInteger captured = BigInteger.ZERO;
        private boolean summed;
        private boolean exhausted;
        private Iterator<Observation> allocation;
        private Selection selected;

        private final class Observation {

            private Hatch hatch;
            private final Runnable observer = this::changed;
            private long available;
            private long recovery = Long.MAX_VALUE;
            private boolean queued;

            private Observation(Hatch hatch) {
                this.hatch = hatch;
            }

            private void changed() {
                if (status == Status.PENDING && !queued) {
                    queued = true;
                    dirty.addLast(this);
                }
            }

            private boolean capture() {
                long previous = available;
                var previousHatch = hatch;
                captured = captured.subtract(BigInteger.valueOf(available));
                if (!hatch.current()) {
                    var chunk = source.level().getChunkSource()
                            .getChunkNow(hatch.position().getX() >> 4, hatch.position().getZ() >> 4);
                    if (chunk != null && chunk.getBlockState(hatch.position()).is(hatch.block()) && chunk.getBlockEntity(hatch.position()) instanceof RecipeBufferComponent.Host replacement) {
                        hatch.buffer().unwatch(observer);
                        hatch = new Hatch(source.level(), chunk, hatch.position(), hatch.block(), replacement.recipeBuffer());
                    }
                }
                boolean current = hatch.current();
                if (current) {
                    // Detach clears subscriptions even if the very same entity is loaded again.
                    hatch.buffer().watch(observer);
                }
                var snapshot = current ? hatch.buffer()
                        .snapshot(flow == Flow.OUTPUT) : new RecipeBufferComponent.RecipeBufferSnapshot(0, Long.MAX_VALUE);
                available = snapshot.amount();
                captured = captured.add(BigInteger.valueOf(available));
                recovery = snapshot.recoveryTick();
                if (recovery != Long.MAX_VALUE) {
                    long expected = recovery;
                    recoveries.add(new Recovery(expected, () -> {
                        if (recovery == expected) {
                            changed();
                        }
                    }));
                }
                return previous != available || previousHatch != hatch;
            }

            private void close() {
                hatch.buffer().unwatch(observer);
            }
        }

        private SelectionPlan(RecipeExecutionTicket source, long amount, String selector, Flow flow) {
            this.source = source;
            this.remaining = amount;
            this.selector = selector;
            this.flow = flow;
            if (amount < 0 || flow == Flow.INPUT && !supported.test(amount)) {
                status = Status.REJECTED;
            }
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int workBudget) {
            source.requireServerThread();
            if (workBudget < 0) {
                throw new IllegalArgumentException("Negative buffered resource work budget");
            }
            int used = 0;
            while (status == Status.PENDING && used < workBudget) {
                step();
                used++;
            }
            return new Progress(status, used);
        }

        private void step() {
            if (!summed) {
                summed = true;
                demand = remaining;
            }
            if (demand == 0) {
                ready();
                return;
            }
            boolean refreshed = false;
            // Once allocation starts, finish its bounded sweep from the captured
            // snapshot. Later notifications stay queued; the selection is rechecked
            // against live hatches before it can be prepared or acquired.
            if (allocation == null) {
                if (!recoveries.isEmpty() && recoveries.peek().tick() <= source.level().getGameTime()) {
                    recoveries.remove().recover().run();
                }
                if (!dirty.isEmpty()) {
                    var observation = dirty.removeFirst();
                    observation.queued = false;
                    if (observation.capture()) {
                        changes.clear();
                    }
                    refreshed = true;
                }
            }

            if (allocation == null && captured.compareTo(BigInteger.valueOf(demand)) >= 0) {
                remaining = demand;
                allocation = observations.iterator();
                if (!refreshed) {
                    return;
                }
            }
            if (allocation != null) {
                if (remaining == 0) {
                    ready();
                } else if (allocation.hasNext()) {
                    var observation = allocation.next();
                    long accepted = Math.min(remaining, observation.available);
                    if (accepted > 0) {
                        changes.add(new Change(observation.hatch, accepted));
                        remaining -= accepted;
                    }
                    if (remaining == 0) {
                        ready();
                    }
                } else {
                    throw new IllegalStateException("Buffered snapshot allocation lost its captured total");
                }
                return;
            }
            if (exhausted) {
                // A miss is only final after all queued updates and due recoveries have
                // been captured, one owner-budgeted step at a time.
                if (!dirty.isEmpty() || !recoveries.isEmpty() && recoveries.peek().tick() <= source.level().getGameTime()) {
                    return;
                }
                detachObservations();
                status = Status.REJECTED;
                return;
            }
            captureCandidate();
        }

        private void ready() {
            selected = new Selection(source, List.copyOf(changes), flow);
            detachObservations();
            status = Status.READY;
        }

        private void captureCandidate() {
            if (blockTypes == null) {
                blockTypes = (flow == Flow.INPUT ? blocks : outputs).get().iterator();
                return;
            }
            if (!positions.hasNext()) {
                if (!blockTypes.hasNext()) {
                    exhausted = true;
                    return;
                }
                block = blockTypes.next();
                positions = source.indexedComponentCandidates(block);
                return;
            }
            var position = positions.next().orElse(null);
            if (position == null || !selector.equals(source.componentSelector(position))) {
                return;
            }
            var chunk = source.level().getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            if (chunk == null || !chunk.getBlockState(position).is(block) || !(chunk.getBlockEntity(position) instanceof RecipeBufferComponent.Host hatch) || !distinct.add(hatch.recipeBuffer())) {
                return;
            }
            var capturedHatch = new Hatch(source.level(), chunk, position.immutable(), block, hatch.recipeBuffer());
            if (!capturedHatch.current()) {
                return;
            }
            // Zero observations are part of an insufficiency proof, too.
            var observation = new Observation(capturedHatch);
            observations.add(observation);
            observation.capture();
        }

        private void detachObservations() {
            observations.forEach(Observation::close);
            dirty.clear();
            recoveries.clear();
        }

        @Override
        public void close() {
            detachObservations();
            observations.clear();
            changes.clear();
            distinct.clear();
            allocation = null;
            selected = null;
            status = Status.REJECTED;
        }

        @Override
        public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
            if (status != Status.READY || selected == null || !selected.current(ticket)) {
                return null;
            }
            return selected.bind(ticket);
        }

        @Override
        public boolean searchCurrent(RecipeExecutionTicket ticket) {
            return status == Status.READY && selected != null && selected.witnessCurrent();
        }
    }

    private static final class Selection {

        private final RecipeExecutionTicket source;
        private final List<Change> changes;
        private final Flow flow;
        private boolean acquired;
        private boolean resolved;
        private boolean committed;

        private Selection(RecipeExecutionTicket source, List<Change> changes, Flow flow) {
            this.source = source;
            this.changes = changes;
            this.flow = flow;
        }

        private boolean current(RecipeExecutionTicket ticket) {
            return source.canRebindPreparation(ticket) && witnessCurrent();
        }

        private boolean witnessCurrent() {
            return !acquired && !resolved && changes.stream().allMatch(
                    change -> change.hatch().current() && flow.available(change.hatch().buffer()) >= change.amount());
        }

        private Batch bind(RecipeExecutionTicket ticket) {
            return new Batch(this, ticket);
        }
    }

    private static final class Batch implements PreparedRecipeResource {

        private final Selection selected;
        private final RecipeExecutionTicket ticket;
        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();

        private Batch(Selection selected, RecipeExecutionTicket ticket) {
            this.selected = selected;
            this.ticket = ticket;
        }

        @Override
        public boolean current() {
            return selected.current(ticket);
        }

        @Override
        public void acquire() {
            ticket.requireServerThread();
            if (!ticket.sameTickStampCurrent() || !selected.witnessCurrent()) {
                throw new IllegalStateException("Stale buffered resource selection");
            }
            selected.acquired = true;
            var phase = transaction.phase();
            for (var change : selected.changes) {
                var lease = phase.enlist(change.hatch().buffer().acquire(), LongEnergyBuffer.Lease::resolve);
                if (!selected.flow.apply(lease, change.amount())) {
                    throw new IllegalStateException("Buffered resource allocation changed before commit");
                }
            }
        }

        @Override
        public void resolve(boolean commit) {
            if (selected.resolved) {
                throw new IllegalStateException("Buffered resource selection already resolved");
            }
            try {
                transaction.resolve(commit);
            } finally {
                selected.resolved = true;
                selected.committed = commit;
            }
        }

        @Override
        public void publish() {
            if (!selected.resolved) {
                throw new IllegalStateException("Unresolved buffered resource selection");
            }
            if (selected.committed) {
                for (var change : selected.changes) {
                    change.hatch().buffer().owner().setChanged();
                }
            }
        }
    }
}
