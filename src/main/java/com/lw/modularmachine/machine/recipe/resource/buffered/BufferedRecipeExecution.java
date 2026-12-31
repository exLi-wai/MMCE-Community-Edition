package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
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
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongPredicate;
import java.util.function.Supplier;

/** Aggregates a paid phase over distinct compatible local buffers. */
public final class BufferedRecipeExecution<D> {

    private final RecipeResourceType<D> type;
    private final RecipeResourceExecution.Tick<D> tick;

    private final Supplier<Set<? extends Block>> blocks;
    private final Supplier<Set<? extends Block>> outputs;
    private final Function<D, List<Amount>> inputRows;
    private final Function<D, List<Amount>> outputRows;
    private final LongPredicate supported;
    private final Function<D, BufferedAmountRecipeData> scalar;

    /** Scalar ports include per-tick routes in admission. */
    public static BufferedRecipeExecution<BufferedAmountRecipeData> scalar(RecipeResourceType<BufferedAmountRecipeData> type, Supplier<Set<? extends Block>> inputs, Supplier<Set<? extends Block>> outputs) {
        return new BufferedRecipeExecution<>(type, inputs, outputs, BufferedAmountRecipeData::inputs, BufferedAmountRecipeData::outputs,
                amount -> amount >= 0, BufferedTickPlanning.tick(type, inputs, outputs), Function.identity());
    }

    static <D> BufferedRecipeExecution<D> inputOnly(RecipeResourceType<D> type, Supplier<Set<? extends Block>> blocks,
                                                    Function<D, List<Amount>> rows, LongPredicate supported) {
        return new BufferedRecipeExecution<>(type, blocks, Set::of, rows, ignored -> List.of(), supported);
    }

    BufferedRecipeExecution(RecipeResourceType<D> type, Supplier<Set<? extends Block>> blocks, Supplier<Set<? extends Block>> outputs,
                            Function<D, List<Amount>> inputRows, Function<D, List<Amount>> outputRows, LongPredicate supported) {
        this(type, blocks, outputs, inputRows, outputRows, supported, RecipeResourceExecution.noTick("Unsupported scalar tick resource " + type.id()), null);
    }

    private BufferedRecipeExecution(RecipeResourceType<D> type, Supplier<Set<? extends Block>> blocks, Supplier<Set<? extends Block>> outputs,
                                    Function<D, List<Amount>> inputRows, Function<D, List<Amount>> outputRows, LongPredicate supported,
                                    RecipeResourceExecution.Tick<D> tick, Function<D, BufferedAmountRecipeData> scalar) {
        this.type = type;
        this.blocks = blocks;
        this.outputs = outputs;
        this.inputRows = inputRows;
        this.outputRows = outputRows;
        this.supported = supported;
        this.tick = tick;
        this.scalar = scalar;
    }

    public RecipeResourceType<D> type() {
        return type;
    }

    public void register(Mods dependency, RecipeResourceExecution.Freeze<D> freeze) {
        RecipeResourceExecutionRegistry.registerPlannedStart(type,
                input -> new RowsPlan(input.ticket(), List.of(input.data()).iterator(), outputRows, input.instances(), Flow.OUTPUT),
                plannedStart(), tick, this::prepareFinish, freeze, (data, registries) -> {
                    if (!dependency.isLoaded()) {
                        throw new IllegalArgumentException(type.id() + " requires " + dependency.modid);
                    }
                });
    }

    private RecipeResourceExecution.PlannedStart<D> plannedStart() {
        if (scalar == null) {
            return this::prepareStart;
        }
        return new RecipeResourceExecution.PlannedStart<>() {

            @Override
            public boolean required(RecipeResourceType<D> descriptor, D data) {
                return needsStart(data);
            }

            @Override
            public RecipeResourcePlanning admission(Supplier<RecipeExecutionTicket> fresh, D data, int instances, RecipeResourceExecution.Freeze<D> freeze) {
                return new RowsPlan(fresh.get(), List.of(data).iterator(), inputRows, instances, Flow.INPUT);
            }

            @Override
            public RecipeResourceExecution.Preparation prepare(RecipeExecutionTicket ticket, List<D> frozenData) {
                return prepareStart(ticket, frozenData);
            }
        };
    }

    private boolean needsStart(D data) {
        return !inputRows.apply(data).isEmpty() || tick.required(data);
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
                this::needsStart,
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

    // Route witnesses are checked before debits, including when both refer to the same port.
    private enum Stage {
        TICK_INPUT,
        TICK_OUTPUT,
        TRANSFER
    }

    private record Group(Stage stage, String selector) implements Comparable<Group> {

        @Override
        public int compareTo(Group other) {
            int order = stage.compareTo(other.stage);
            return order == 0 ? selector.compareTo(other.selector) : order;
        }
    }

    private final class RowsPlan implements RecipeResourceExecution.Output, RecipeSearchResource.FailureWitness {

        private final RecipeExecutionTicket source;
        private final Iterator<D> declarations;
        private final Function<D, List<Amount>> rows;
        private final int instances;
        private final Flow flow;
        private final Map<Group, Long> totals = new TreeMap<>();
        private Stage stage = Stage.TRANSFER;
        private D declaration;
        private final List<SelectionPlan> plans = new ArrayList<>();
        private Iterator<Amount> row = Collections.emptyIterator();
        private Iterator<Map.Entry<Group, Long>> groups;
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
                            totals.merge(new Group(stage, value.selector()), Math.multiplyExact(value.amount(), instances), Math::addExact);
                        } catch (ArithmeticException overflow) {
                            status = Status.REJECTED;
                        }
                    } else if (stage == Stage.TICK_INPUT) {
                        stage = Stage.TICK_OUTPUT;
                        row = scalar.apply(declaration).perTickOutputs().iterator();
                    } else if (stage == Stage.TICK_OUTPUT) {
                        stage = Stage.TRANSFER;
                        row = rows.apply(declaration).iterator();
                    } else if (declarations.hasNext()) {
                        declaration = declarations.next();
                        if (flow == Flow.INPUT && scalar != null && tick.required(declaration)) {
                            stage = Stage.TICK_INPUT;
                            row = scalar.apply(declaration).perTickInputs().iterator();
                        } else {
                            row = rows.apply(declaration).iterator();
                        }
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
                    var key = group.getKey();
                    var direction = key.stage() == Stage.TICK_OUTPUT ? Flow.OUTPUT : flow;
                    active = new SelectionPlan(source, group.getValue(), key.selector(), direction, key.stage() != Stage.TRANSFER);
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
            boolean transferred = false;
            try {
                for (var plan : plans) {
                    var participant = plan.prepared(ticket);
                    if (participant == null) {
                        return null;
                    }
                    participants.add(participant);
                }
                var batch = combine(participants);
                transferred = true;
                return batch;
            } finally {
                if (!transferred) {
                    RecipeResourceTransaction.resolveAll(false, participants, PreparedRecipeResource::resolve);
                }
            }
        }

        @Override
        public boolean searchCurrent(RecipeExecutionTicket ticket) {
            return status == Status.READY && plans.stream().allMatch(plan -> plan.searchCurrent(ticket));
        }

        @Override
        public RecipeSearchResource.FailureProof failureProof() {
            return active == null ? null : active.failureProof();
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
                RecipeResourceTransaction.publishAll(participants, PreparedRecipeResource::publish, error -> ModularMachine.LOGGER.warn("Failed to notify committed buffered group", error));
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
                         RecipeExecutionTicket source,
                         ServerLevel level,
                         LevelChunk chunk,
                         BlockPos position,
                         Block block,
                         RecipeBufferComponent buffer, RecipeResourceType<?> type, UUID identity, boolean output, String selector) {

        private boolean current() {
            var loaded = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            return loaded == chunk && chunk.getBlockState(position).is(block) && selector.equals(source.componentSelector(position)) && identity.equals(buffer.identity()) && RecipeBufferComponent.resolve(chunk.getBlockEntity(position), type, output) == buffer;
        }
    }

    private record FailureContext(RecipeExecutionTicket source) implements RecipeSearchResource.FailureProof {

        @Override
        public boolean current() {
            return source.preparationContextCurrent();
        }
    }

    private record FailurePort(Hatch hatch, Flow flow, long amount, long stored) implements RecipeSearchResource.FailureProof {

        @Override
        public boolean current() {
            return hatch.current() && flow.available(hatch.buffer()) == amount && hatch.buffer().stored() == stored;
        }
    }

    private record MissingRoute(
                                RecipeExecutionTicket source,
                                ServerLevel level,
                                BlockPos position,
                                Block block,
                                RecipeResourceType<?> type,
                                boolean output,
                                String selector)
            implements RecipeSearchResource.FailureProof {

        @Override
        public boolean current() {
            var chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            if (chunk == null) {
                return true;
            }
            if (!chunk.getBlockState(position).is(block) || !selector.equals(source.componentSelector(position))) {
                return false;
            }
            var entity = chunk.getBlockEntity(position);
            if (RecipeBufferComponent.differentPort(entity, type, output)) {
                return true;
            }
            return RecipeBufferComponent.resolve(entity, type, output) == null;
        }
    }

    private record BufferedFailureProof(List<RecipeSearchResource.FailureProof> checks)
            implements RecipeSearchResource.FailureProof {

        @Override
        public boolean current() {
            return checks.stream().allMatch(RecipeSearchResource.FailureProof::current);
        }
    }

    private record Recovery(long tick, Runnable recover) implements Comparable<Recovery> {

        @Override
        public int compareTo(Recovery other) {
            return Long.compare(tick, other.tick);
        }
    }

    private final class SelectionPlan implements RecipeResourceExecution.Output, RecipeSearchResource.FailureWitness {

        private final RecipeExecutionTicket source;
        private final String selector;
        private final Flow flow;
        private final boolean routeOnly;
        private Hatch route;
        private final List<Change> changes = new ArrayList<>();
        private final List<Observation> observations = new ArrayList<>();
        private final ArrayDeque<Observation> dirty = new ArrayDeque<>();
        private final PriorityQueue<Recovery> recoveries = new PriorityQueue<>();
        private final Set<RecipeBufferComponent> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<BlockPos> missingPositions = new HashSet<>();
        private List<RecipeSearchResource.FailureProof> failureChecks;
        private Status status = Status.PENDING;
        private Iterator<? extends Block> blockTypes;
        private Iterator<Optional<BlockPos>> positions = Collections.emptyIterator();
        private Block block;
        private long remaining;
        private final long demand;
        private BigInteger captured = BigInteger.ZERO;
        private boolean exhausted;
        private Iterator<Observation> allocation;
        private Selection selected;
        private RecipeSearchResource.FailureProof failureProof;

        private final class Observation {

            private Hatch hatch;
            private final Runnable observer = this::changed;
            private long available;
            private long stored;
            private boolean mounted;
            private int proofIndex = -1;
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

            private RecipeSearchResource.FailureProof snapshotProof() {
                if (!mounted) {
                    return new MissingRoute(source, hatch.level(), hatch.position(), hatch.block(), type, hatch.output(), selector);
                }
                return new FailurePort(hatch, flow, available, stored);
            }

            private void capture() {
                captured = captured.subtract(BigInteger.valueOf(available));
                if (!hatch.current()) {
                    var chunk = source.level().getChunkSource()
                            .getChunkNow(hatch.position().getX() >> 4, hatch.position().getZ() >> 4);
                    hatch.buffer().unwatch(observer);
                    var replacement = captureHatch(chunk, hatch.position(), hatch.block());
                    if (replacement != null) {
                        hatch = replacement;
                    }
                }
                mounted = hatch.current();
                if (mounted) {
                    // Detach clears subscriptions even if the very same entity is loaded again.
                    hatch.buffer().watch(observer);
                }
                var snapshot = mounted ? hatch.buffer()
                        .snapshot(flow == Flow.OUTPUT) : new RecipeBufferComponent.RecipeBufferSnapshot(0, Long.MAX_VALUE, 0);
                available = snapshot.amount();
                stored = snapshot.stored();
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
                // Capture the rejection witness with the port, once per budgeted
                // observation. A refill replaces its slot without a second sweep.
                if (proofIndex < 0) {
                    beginFailureProof();
                    proofIndex = failureChecks.size();
                    failureChecks.add(snapshotProof());
                } else {
                    failureChecks.set(proofIndex, snapshotProof());
                }
            }

            private void close() {
                hatch.buffer().unwatch(observer);
            }
        }

        private SelectionPlan(RecipeExecutionTicket source, long amount, String selector, Flow flow, boolean routeOnly) {
            this.routeOnly = routeOnly;
            this.source = source;
            this.demand = amount;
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
                    observation.capture();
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
                beginFailureProof();
                // Transfer exclusive ownership. Closing this plan must neither
                // mutate the proof nor copy every captured port in the last step.
                failureProof = new BufferedFailureProof(Collections.unmodifiableList(failureChecks));
                failureChecks = null;
                detachObservations();
                status = Status.REJECTED;
                return;
            }
            captureCandidate();
        }

        private void ready() {
            selected = new Selection(source, List.copyOf(changes), flow, route);
            detachObservations();
            status = Status.READY;
        }

        private Hatch captureHatch(LevelChunk chunk, BlockPos position, Block expected) {
            if (chunk == null || !chunk.getBlockState(position).is(expected) || !selector.equals(source.componentSelector(position))) {
                return null;
            }
            var buffer = RecipeBufferComponent.resolve(chunk.getBlockEntity(position), type, flow == Flow.OUTPUT);
            if (buffer == null) {
                return null;
            }
            return new Hatch(source, source.level(), chunk, position.immutable(), expected, buffer, type, buffer.identity(), flow == Flow.OUTPUT, selector);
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
            var capturedHatch = captureHatch(chunk, position, block);
            if (capturedHatch == null) {
                rememberMissingRoute(position, block, chunk);
                return;
            }
            if (!distinct.add(capturedHatch.buffer())) {
                return;
            }
            // Zero observations are part of an insufficiency proof, too.
            if (routeOnly) {
                route = capturedHatch;
                ready();
                return;
            }
            var observation = new Observation(capturedHatch);
            observations.add(observation);
            observation.capture();
        }

        private void beginFailureProof() {
            if (failureChecks == null) {
                failureChecks = new ArrayList<>();
                failureChecks.add(new FailureContext(source));
            }
        }

        private void rememberMissingRoute(BlockPos position, Block expected, LevelChunk chunk) {
            if (chunk != null && !chunk.getBlockState(position).is(expected)) {
                return;
            }
            if (missingPositions.add(position.immutable())) {
                beginFailureProof();
                failureChecks.add(new MissingRoute(source, source.level(), position.immutable(), expected, type, flow == Flow.OUTPUT, selector));
            }
        }

        private void detachObservations() {
            observations.forEach(Observation::close);
            observations.clear();
            dirty.clear();
            recoveries.clear();
        }

        @Override
        public void close() {
            detachObservations();
            changes.clear();
            distinct.clear();
            missingPositions.clear();
            failureChecks = null;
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
            return status == Status.READY && selected != null && selected.witnessCurrent(ticket);
        }

        @Override
        public RecipeSearchResource.FailureProof failureProof() {
            return failureProof;
        }
    }

    private static final class Selection {

        private final RecipeExecutionTicket source;
        private final List<Change> changes;
        private final Flow flow;
        private boolean acquired;
        private boolean resolved;
        private boolean committed;

        private final Hatch route;

        private Selection(RecipeExecutionTicket source, List<Change> changes, Flow flow, Hatch route) {
            this.route = route;
            this.source = source;
            this.changes = changes;
            this.flow = flow;
        }

        private boolean current(RecipeExecutionTicket ticket) {
            return source.canRebindPreparation(ticket) && witnessCurrent(ticket);
        }

        private boolean witnessCurrent(RecipeExecutionTicket ticket) {
            if (route != null && (!route.current() || !route.selector().equals(ticket.componentSelector(route.position())))) {
                return false;
            }
            return !acquired && !resolved && changes.stream().allMatch(
                    change -> change.hatch().current() && change.hatch().selector().equals(ticket.componentSelector(change.hatch().position())) && flow.available(change.hatch().buffer()) >= change.amount());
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
            if (!ticket.sameTickStampCurrent() || !selected.witnessCurrent(ticket)) {
                throw new IllegalStateException("Stale buffered resource selection");
            }
            selected.acquired = true;
            var phase = transaction.phase();
            for (var change : selected.changes) {
                var lease = phase.enlist(change.hatch().buffer().reserve(change.hatch().identity()), LongEnergyBuffer.Lease::resolve);
                if (!selected.flow.apply(lease, change.amount())) {
                    throw new IllegalStateException("Buffered resource allocation changed before commit");
                }
            }
        }

        @Override
        public void resolve(boolean commit) {
            if (selected.resolved || commit && !selected.acquired) {
                throw new IllegalStateException("Invalid buffered resource resolution");
            }
            selected.resolved = true;
            transaction.resolve(commit);
            selected.committed = commit;
        }

        @Override
        public void publish() {
            if (!selected.resolved) {
                throw new IllegalStateException("Unresolved buffered resource selection");
            }
            if (selected.committed) {
                RecipeResourceTransaction.publishAll(selected.changes, change -> change.hatch().buffer().publish(), error -> ModularMachine.LOGGER.warn("Failed to notify committed buffer", error));
            }
        }
    }
}
