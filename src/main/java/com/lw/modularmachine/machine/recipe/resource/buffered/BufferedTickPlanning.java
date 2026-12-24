package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Run;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickResult;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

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

    private record Stock(BlockPos position, Block block, UUID identity, long available, boolean output, String selector) {}

    private record Change(Stock stock, long amount) {}

    private final long structureRevision;
    private final long definitionEpoch;
    private final List<Run<BufferedAmountRecipeData>> runs;
    private final Set<? extends Block> inputs;
    private final Set<? extends Block> outputs;
    private final Map<Key, Long> totals = new LinkedHashMap<>();
    private final List<Stock> stocks = new ArrayList<>();
    private final List<Change> changes = new ArrayList<>();
    private final Set<UUID> distinct = new HashSet<>();
    private Iterator<Amount> rows = Collections.emptyIterator();
    private Iterator<? extends Block> blocks;
    private Iterator<Optional<BlockPos>> positions = Collections.emptyIterator();
    private Iterator<Map.Entry<Key, Long>> claims;
    private Key claim;
    private Block block;
    private long remaining;
    private int runIndex;
    private int stockIndex;
    private boolean output;
    private int stage;
    private TickStatus status = TickStatus.PENDING;
    private boolean closed;
    private RecipeExecutionTicket fresh;

    private BufferedTickPlanning(RecipeExecutionTicket ticket, List<Run<BufferedAmountRecipeData>> runs, Set<? extends Block> inputs, Set<? extends Block> outputs) {
        structureRevision = ticket.structureRevision();
        definitionEpoch = ticket.definitionEpoch();
        this.runs = List.copyOf(runs);
        this.inputs = inputs;
        this.outputs = outputs;
        fresh = ticket;
    }

    static <D> RecipeResourceExecution.Tick<D> tick(RecipeResourceType<D> type, Supplier<Set<? extends Block>> inputs, Supplier<Set<? extends Block>> outputs) {
        return new RecipeResourceExecution.Tick<>() {

            @Override
            public boolean required(D data) {
                return data instanceof BufferedAmountRecipeData scalar && (!scalar.perTickInputs().isEmpty() || !scalar.perTickOutputs().isEmpty());
            }

            @Override
            public TickResult prepare(StructureService.StructureSubject owner, List<Run<D>> runs) {
                var ticket = RecipeExecutionTicket.captureComponents(owner).orElse(null);
                if (ticket == null) {
                    return TickResult.failed(TickStatus.STALE);
                }
                var claims = runs.stream().map(run -> new Run<>(run.run(), (BufferedAmountRecipeData) run.data())).toList();
                if (type != RecipeResourceDefinitions.MANA && type != RecipeResourceDefinitions.LIFE_ESSENCE) {
                    throw new IllegalArgumentException("Unsupported scalar tick resource " + type.id());
                }
                return TickOutputWork.forOwner(owner).prepare(
                        ticket.level().getGameTime(),
                        BufferedTickPlanning.class,
                        type,
                        claims.getFirst().run().runId(),
                        previous -> previous.matches(ticket, claims),
                        () -> new BufferedTickPlanning(ticket, claims, inputs.get(), outputs.get()));
            }
        };
    }

    @Override
    public void detach() {
        fresh = null;
    }

    private boolean matches(RecipeExecutionTicket ticket, List<Run<BufferedAmountRecipeData>> values) {
        if (closed || status != TickStatus.PENDING && status != TickStatus.READY || ticket.structureRevision() != structureRevision || ticket.definitionEpoch() != definitionEpoch || !runs.equals(values)) {
            return false;
        }
        fresh = ticket;
        return true;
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
                try {
                    totals.merge(new Key(output, row.selector()), row.amount(), Math::addExact);
                } catch (ArithmeticException overflow) {
                    status = output ? TickStatus.OUTPUT_BLOCKED : TickStatus.INSUFFICIENT;
                }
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
                var chunk = fresh.level().getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
                if (chunk == null || !chunk.getBlockState(position).is(block) || !(chunk.getBlockEntity(position) instanceof RecipeBufferComponent.Host hatch) || !distinct.add(hatch.recipeBuffer().identity())) {
                    return;
                }
                stocks.add(
                        new Stock(
                                position.immutable(),
                                block,
                                hatch.recipeBuffer().identity(),
                                output ? hatch.recipeBuffer().space() : hatch.recipeBuffer().available(),
                                output,
                                fresh.componentSelector(position)));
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
                status = TickStatus.READY;
                return;
            }
            var value = claims.next();
            claim = value.getKey();
            remaining = value.getValue();
            stockIndex = 0;
            return;
        }
        if (stockIndex == stocks.size()) {
            status = claim.output() ? TickStatus.OUTPUT_BLOCKED : TickStatus.INSUFFICIENT;
            return;
        }
        var stock = stocks.get(stockIndex++);
        if (stock.output() == claim.output() && stock.selector().equals(claim.selector())) {
            long amount = Math.min(remaining, stock.available());
            if (amount > 0) {
                changes.add(new Change(stock, amount));
                remaining -= amount;
            }
            if (remaining == 0) {
                claim = null;
            }
        }
    }

    @Override
    public TickResult prepared() {
        if (pending()) {
            return TickResult.pending();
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
                for (var change : selectedChanges) {
                    var buffer = buffer(ticket, change.stock());
                    var lease = phase.enlist(buffer.acquire(), LongEnergyBuffer.Lease::resolve);
                    buffers.add(buffer);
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
                buffers.forEach(buffer -> buffer.owner().setChanged());
            }
        });
    }

    private static RecipeBufferComponent buffer(RecipeExecutionTicket ticket, Stock stock) {
        var chunk = ticket.level().getChunkSource().getChunkNow(stock.position().getX() >> 4, stock.position().getZ() >> 4);
        return chunk != null && chunk.getBlockState(stock.position()).is(stock.block()) && chunk.getBlockEntity(stock.position()) instanceof RecipeBufferComponent.Host hatch && stock.identity().equals(hatch.recipeBuffer().identity()) ? hatch.recipeBuffer() : null;
    }

    private static boolean current(RecipeExecutionTicket ticket, Change change) {
        var buffer = buffer(ticket, change.stock());
        return buffer != null && change.stock().selector().equals(ticket.componentSelector(change.stock().position())) && (change.stock().output() ? buffer.space() : buffer.available()) >= change.amount();
    }

    @Override
    public void close() {
        closed = true;
        detach();
        stocks.clear();
        changes.clear();
        totals.clear();
        rows = Collections.emptyIterator();
        positions = Collections.emptyIterator();
    }
}
