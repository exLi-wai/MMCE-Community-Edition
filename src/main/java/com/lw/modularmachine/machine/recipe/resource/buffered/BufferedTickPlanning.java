package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Run;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Detached, owner-budgeted scalar tick allocation. Live objects only exist
 * during a visit.
 */
final class BufferedTickPlanning implements TickOutputWork.TicketPlan {

    private record Key(boolean output, String selector) {}

    private record Stock(RecipeResourceType<?> type, BlockPos position, Block block, UUID identity, long available, boolean output, String selector) {}

    private record Change(Stock stock, long amount) {}

    private final RecipeResourceType<?> type;
    private final long generation;
    private final long structureRevision;
    private final long definitionEpoch;
    private final List<Run<BufferedAmountRecipeData>> runs;
    private final Set<? extends Block> inputs;
    private final Set<? extends Block> outputs;
    // Each paid run and each physical port fits in a long. Their combined demand may not.
    private final Map<Key, BigInteger> totals = new LinkedHashMap<>();
    private final Set<Key> routes = new HashSet<>();
    private final Set<Key> invalidRoutes = new HashSet<>();
    private final List<Stock> stocks = new ArrayList<>();
    private final List<Change> changes = new ArrayList<>();
    private final Set<UUID> distinct = new HashSet<>();
    private Iterator<Amount> rows = Collections.emptyIterator();
    private Iterator<? extends Block> blocks;
    private Iterator<Optional<BlockPos>> positions = Collections.emptyIterator();
    private Iterator<Map.Entry<Key, BigInteger>> claims;
    private Key claim;
    private Block block;
    private BigInteger remaining;
    private int runIndex;
    private int stockIndex;
    private boolean output;
    private int stage;
    private TickStatus status = TickStatus.PENDING;
    private boolean insufficient;
    private boolean closed;
    private RecipeExecutionTicket fresh;

    private BufferedTickPlanning(RecipeResourceType<?> type, RecipeExecutionTicket ticket, List<Run<BufferedAmountRecipeData>> runs, Set<? extends Block> inputs, Set<? extends Block> outputs) {
        this.type = type;
        generation = ticket.generation();
        structureRevision = ticket.structureRevision();
        definitionEpoch = ticket.definitionEpoch();
        this.runs = List.copyOf(runs);
        this.inputs = inputs;
        this.outputs = outputs;
        fresh = ticket;
    }

    static RecipeResourceExecution.Tick<BufferedAmountRecipeData> tick(RecipeResourceType<BufferedAmountRecipeData> type, Supplier<Set<? extends Block>> inputs, Supplier<Set<? extends Block>> outputs) {
        return new RecipeResourceExecution.Tick<>() {

            @Override
            public boolean required(BufferedAmountRecipeData data) {
                return !data.perTickInputs().isEmpty() || !data.perTickOutputs().isEmpty();
            }

            @Override
            public TickResult prepare(StructureService.StructureSubject owner, List<Run<BufferedAmountRecipeData>> claims) {
                var ticket = RecipeExecutionTicket.captureComponents(owner).orElse(null);
                if (ticket == null) {
                    return TickResult.failed(TickStatus.STALE);
                }
                return TickOutputWork.forOwner(owner).prepare(
                        ticket.level().getGameTime(),
                        BufferedTickPlanning.class,
                        type,
                        claims.getFirst().run().runId(),
                        previous -> previous.matches(ticket, claims),
                        () -> new BufferedTickPlanning(type, ticket, claims, inputs.get(), outputs.get()));
            }
        };
    }

    @Override
    public void detach() {
        fresh = null;
    }

    private boolean matches(RecipeExecutionTicket ticket, List<Run<BufferedAmountRecipeData>> values) {
        if (closed || ticket.generation() != generation || ticket.structureRevision() != structureRevision || ticket.definitionEpoch() != definitionEpoch || !runs.equals(values)) {
            return false;
        }
        fresh = ticket;
        // A completed shortage may be retained while another resource consumes the
        // shared owner budget. Reuse it only while its captured routes, identities,
        // structure context and available amounts are unchanged.
        if (status == TickStatus.INSUFFICIENT) {
            return shortageCurrent();
        }
        return status == TickStatus.PENDING || status == TickStatus.READY;
    }

    @Override
    public boolean pending() {
        return !closed && status == TickStatus.PENDING;
    }

    @Override
    public int advance(int budget) {
        if (budget < 0 || closed) {
            throw new IllegalArgumentException("Invalid scalar tick budget");
        }
        if (fresh == null) {
            return 0;
        }
        int used = 0;
        while (pending() && used < budget) {
            used++;
            step();
        }
        return used;
    }

    private void step() {
        if (stage == 0) {
            if (rows.hasNext()) {
                var row = rows.next();
                totals.merge(new Key(output, row.selector()), BigInteger.valueOf(row.amount()), BigInteger::add);
            } else if (runIndex < runs.size()) {
                var run = runs.get(runIndex++);
                if (!run.run().matchesInputGroups(fresh) || fresh.forRun(run.run()).isEmpty()) {
                    status = TickStatus.STALE;
                    return;
                }
                rows = (output ? run.data().perTickOutputs() : run.data().perTickInputs()).iterator();
            } else if (!output) {
                output = true;
                runIndex = 0;
            } else {
                output = false;
                blocks = inputs.iterator();
                stage = 1;
            }
            return;
        }
        if (stage == 1) {
            if (positions.hasNext()) {
                var position = positions.next().orElse(null);
                if (position == null) {
                    return;
                }
                var key = new Key(output, fresh.componentSelector(position));
                if (!totals.containsKey(key)) {
                    return;
                }
                var chunk = fresh.level().getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
                if (chunk == null) {
                    invalidRoutes.add(key);
                    return;
                }
                if (!chunk.getBlockState(position).is(block)) {
                    return;
                }
                var entity = chunk.getBlockEntity(position);
                if (RecipeBufferComponent.differentPort(entity, type, output)) {
                    return;
                }
                var buffer = RecipeBufferComponent.resolve(entity, type, output);
                if (buffer == null) {
                    invalidRoutes.add(key);
                    return;
                }
                if (distinct.add(buffer.identity())) {
                    routes.add(key);
                    stocks.add(new Stock(type, position.immutable(), block, buffer.identity(),
                            output ? buffer.space() : buffer.available(), output, key.selector()));
                }
            } else if (blocks.hasNext()) {
                block = blocks.next();
                positions = fresh.indexedComponentCandidates(block);
            } else if (!output) {
                output = true;
                blocks = outputs.iterator();
            } else {
                claims = totals.entrySet().iterator();
                stage = 2;
            }
            return;
        }
        if (claim == null) {
            if (!claims.hasNext()) {
                if (insufficient) {
                    status = TickStatus.INSUFFICIENT;
                } else {
                    status = TickStatus.READY;
                }
                return;
            }
            var value = claims.next();
            claim = value.getKey();
            if (!routes.contains(claim)) {
                status = claim.output() ? TickStatus.MISSING_OUTPUT : TickStatus.MISSING_INPUT;
                return;
            }
            remaining = value.getValue();
            stockIndex = 0;
            return;
        }
        if (stockIndex == stocks.size()) {
            if (invalidRoutes.contains(claim)) {
                status = TickStatus.STALE;
            } else if (claim.output()) {
                status = TickStatus.OUTPUT_BLOCKED;
            } else {
                // A missing route or blocked output must not trigger a destructive policy.
                insufficient = true;
                claim = null;
            }
            return;
        }
        var stock = stocks.get(stockIndex++);
        if (stock.output() == claim.output() && stock.selector().equals(claim.selector())) {
            var amount = remaining.min(BigInteger.valueOf(stock.available()));
            if (amount.signum() > 0) {
                changes.add(new Change(stock, amount.longValueExact()));
                remaining = remaining.subtract(amount);
            }
            if (remaining.signum() == 0) {
                claim = null;
            }
        }
    }

    @Override
    public TickResult prepared() {
        if (pending()) {
            return TickResult.pending();
        }
        if (status == TickStatus.INSUFFICIENT && !shortageCurrent()) {
            status = TickStatus.STALE;
        }
        if (closed || status != TickStatus.READY || fresh == null) {
            return TickResult.failed(status);
        }
        var ticket = fresh;
        var selectedChanges = List.copyOf(changes);
        if (!selectedChanges.stream().allMatch(change -> current(ticket, change))) {
            status = TickStatus.STALE;
            return TickResult.failed(status);
        }
        return TickResult.ready(new PreparedRecipeResource() {

            private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
            private final List<RecipeBufferComponent> buffers = new ArrayList<>();
            private boolean acquired;
            private boolean resolved;
            private boolean committed;

            @Override
            public boolean current() {
                return !acquired && !resolved && ticket.sameTickStampCurrent() && selectedChanges.stream().allMatch(change -> BufferedTickPlanning.current(ticket, change));
            }

            @Override
            public void acquire() {
                if (!current()) {
                    throw new IllegalStateException("Stale scalar tick preparation");
                }
                acquired = true;
                var phase = transaction.phase();
                // Finish host lookups before taking the first lease.
                for (var change : selectedChanges) {
                    var buffer = buffer(ticket, change.stock());
                    if (buffer == null) {
                        throw new IllegalStateException("Scalar tick host replaced");
                    }
                    buffers.add(buffer);
                }
                for (int index = 0; index < selectedChanges.size(); index++) {
                    var change = selectedChanges.get(index);
                    var buffer = buffers.get(index);
                    var lease = phase.enlist(buffer.reserve(change.stock().identity()), LongEnergyBuffer.Lease::resolve);
                    if (!(change.stock().output() ? lease.insertExact(change.amount()) : lease.extractExact(change.amount()))) {
                        throw new IllegalStateException("Scalar tick allocation changed");
                    }
                }
            }

            @Override
            public void resolve(boolean commit) {
                if (resolved || commit && !acquired) {
                    throw new IllegalStateException("Resolved scalar tick");
                }
                resolved = true;
                transaction.resolve(commit);
                committed = commit;
            }

            @Override
            public void publish() {
                if (!committed) {
                    throw new IllegalStateException("Uncommitted scalar tick");
                }
                RecipeResourceTransaction.publishAll(buffers, RecipeBufferComponent::publish, error -> ModularMachine.LOGGER.warn("Failed to notify committed tick buffer", error));
            }
        });
    }

    // Check the captured ports both before and after the policy, without replaying
    // the declaration rows or borrowing another owner's tick budget.
    private boolean shortageCurrent() {
        if (fresh == null || !fresh.preparationContextCurrent()) {
            return false;
        }
        for (var stock : stocks) {
            var buffer = buffer(fresh, stock);
            if (buffer == null || !stock.selector().equals(fresh.componentSelector(stock.position()))) {
                return false;
            }
            long available = stock.output() ? buffer.space() : buffer.available();
            if (available != stock.available()) {
                return false;
            }
        }
        return true;
    }

    private static RecipeBufferComponent buffer(RecipeExecutionTicket ticket, Stock stock) {
        var chunk = ticket.level().getChunkSource().getChunkNow(stock.position().getX() >> 4, stock.position().getZ() >> 4);
        if (chunk == null || !chunk.getBlockState(stock.position()).is(stock.block())) {
            return null;
        }
        var buffer = RecipeBufferComponent.resolve(chunk.getBlockEntity(stock.position()), stock.type(), stock.output());
        return buffer != null && stock.identity().equals(buffer.identity()) ? buffer : null;
    }

    private static boolean current(RecipeExecutionTicket ticket, Change change) {
        var buffer = buffer(ticket, change.stock());
        return buffer != null && change.stock().selector().equals(ticket.componentSelector(change.stock().position())) && (change.stock().output() ? buffer.space() : buffer.available()) >= change.amount();
    }

    @Override
    public void close() {
        closed = true;
        detach();
        routes.clear();
        invalidRoutes.clear();
        distinct.clear();
        stocks.clear();
        changes.clear();
        totals.clear();
        rows = Collections.emptyIterator();
        positions = Collections.emptyIterator();
    }
}
