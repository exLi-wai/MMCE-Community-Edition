package com.lw.modularmachine.machine.recipe.resource.pneumatic;

import com.lw.modularmachine.api.recipe.CompressedAirRecipeData;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

public final class CompressedAirRecipeExecution {

    private CompressedAirRecipeExecution() {}

    public static void register() {
        RecipeResourceExecutionRegistry.registerPlannedStart(
                RecipeResourceDefinitions.COMPRESSED_AIR,
                input -> new AirPlan(input.ticket(), List.of(input.data()).iterator(), input.instances(), Flow.OUTPUT),
                CompressedAirRecipeExecution::prepareStart,
                RecipeResourceExecution.noTick("Compressed air is not a per-tick resource"),
                CompressedAirRecipeExecution::prepareFinish,
                CompressedAirRecipeData::scaled,
                (data, registries) -> {
                    if (!Mods.PNEUMATIC_CRAFT.isLoaded()) {
                        throw new IllegalArgumentException("Compressed air requires PneumaticCraft");
                    }
                });
    }

    public static RecipeResourceExecution.Output searchInputs(RecipeExecutionTicket ticket, CompressedAirRecipeData data) {
        return new AirPlan(ticket, List.of(data).iterator(), 1, Flow.INPUT);
    }

    public static RecipeResourcePlanning searchOutputs(RecipeExecutionTicket ticket, CompressedAirRecipeData data) {
        return new AirPlan(ticket, List.of(data).iterator(), 1, Flow.OUTPUT);
    }

    static RecipeResourceExecution.Preparation prepareStart(RecipeExecutionTicket ticket, List<CompressedAirRecipeData> frozenData) {
        return new AirPlan(ticket, frozenData.iterator(), 1, Flow.INPUT);
    }

    private static RecipeResourceExecution.Output prepareFinish(RecipeExecutionTicket ticket, List<RecipeResourceExecution.Run<CompressedAirRecipeData>> runs) {
        return new AirPlan(ticket, runs.stream().map(RecipeResourceExecution.Run::data).iterator(), 1, Flow.OUTPUT);
    }

    /**
     * Detached endpoint seam; it uses the same budgeted selection as native
     * planning.
     */
    static AirPlan inputs(List<CompressedAirHatch> hatches, List<Amount> claims) {
        var declarations = claims.stream().map(amount -> new CompressedAirRecipeData(Optional.of(amount), Optional.empty()))
                .iterator();
        return new AirPlan(hatches.iterator(), declarations, Flow.INPUT);
    }

    static AirPlan outputs(List<CompressedAirHatch> hatches, List<Amount> claims) {
        var declarations = claims.stream().map(amount -> new CompressedAirRecipeData(Optional.empty(), Optional.of(amount)))
                .iterator();
        return new AirPlan(hatches.iterator(), declarations, Flow.OUTPUT);
    }

    private record AirClaim(float pressure, String selector) {}

    private enum Flow {
        INPUT,
        OUTPUT
    }

    private enum Stage {
        AGGREGATE,
        HATCHES,
        CLAIM,
        ALLOCATE,
        CHANGES
    }

    private static final class AirStock {

        private final CompressedAirHatch hatch;
        private final String selector;
        private final int index;
        // The hatch retains this weakly; planning keeps it live until close().
        private final Runnable changed;
        private final CompressedAirHatch.Observation observation;
        private int before;
        private int volume;
        private int outputSpace;
        private boolean current;
        private boolean dirty;
        private long allocationGeneration;
        private long remaining;

        private AirStock(CompressedAirHatch hatch, AirPlan plan, int index, String selector) {
            this.hatch = hatch;
            this.selector = selector;
            this.index = index;
            changed = () -> plan.changed(this);
            observation = hatch.observeAirChanges(changed);
            capture();
        }

        private boolean capture() {
            boolean nextCurrent = hatch.current();
            int nextBefore = hatch.air();
            int nextVolume = hatch.volume();
            int nextOutputSpace = hatch.outputSpace();
            boolean changed = current != nextCurrent || before != nextBefore || volume != nextVolume || outputSpace != nextOutputSpace;
            current = nextCurrent;
            before = nextBefore;
            volume = nextVolume;
            outputSpace = nextOutputSpace;
            return changed;
        }

        private long remaining(long generation) {
            if (allocationGeneration != generation) {
                allocationGeneration = generation;
                remaining = before;
            }
            return remaining;
        }
    }

    static final class AirPlan implements RecipeResourceExecution.Output {

        private final RecipeExecutionTicket source;
        private final Iterator<CompressedAirRecipeData> declarations;
        private final int instances;
        private final Flow flow;
        private final Iterator<CompressedAirHatch> suppliedHatches;
        private final Map<AirClaim, Long> totals = new TreeMap<>(
                Comparator.comparing(AirClaim::pressure, Comparator.reverseOrder()).thenComparing(AirClaim::selector));
        private final List<AirStock> stocks = new ArrayList<>();
        private final ArrayDeque<AirStock> dirtyStocks = new ArrayDeque<>();
        private final List<AirChange> changes = new ArrayList<>();
        private final List<PressureUse> pressureUses = new ArrayList<>();
        private final Set<CompressedAirHatch> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<CompressedAirHatch, Integer> plannedOutputChanges = new IdentityHashMap<>();
        private Stage stage = Stage.AGGREGATE;
        private Status status = Status.PENDING;
        private Block block;
        private Iterator<Optional<BlockPos>> positions;
        private Iterator<Map.Entry<AirClaim, Long>> claims;
        private Iterator<Amount> rows = Collections.emptyIterator();
        private String selector = "";
        private long remaining;
        private long allocationGeneration;
        private float pressure;
        private int cursor;
        private int retryCursor = -1;
        private Batch selected;
        private boolean closed;

        private AirPlan(RecipeExecutionTicket source, Iterator<CompressedAirRecipeData> declarations, int instances, Flow flow) {
            this.source = source;
            this.declarations = declarations;
            this.instances = instances;
            this.flow = flow;
            suppliedHatches = null;
        }

        private AirPlan(Iterator<CompressedAirHatch> suppliedHatches, Iterator<CompressedAirRecipeData> declarations, Flow flow) {
            source = null;
            this.suppliedHatches = suppliedHatches;
            this.declarations = declarations;
            this.flow = flow;
            instances = 1;
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            if (source != null) {
                source.requireServerThread();
            }
            if (budget < 0) {
                throw new IllegalArgumentException("Negative compressed-air planning budget");
            }
            int used = 0;
            while (!closed && status == Status.PENDING && used < budget) {
                used++;
                if (!dirtyStocks.isEmpty()) {
                    refreshStock();
                }
                // Fold one coalesced stock refresh into this work slice. Notifications
                // must not consume the entire owner budget while the plan is pending.
                switch (stage) {
                    case AGGREGATE -> aggregate();
                    case HATCHES -> captureHatch();
                    case CLAIM -> nextClaim();
                    case ALLOCATE -> allocate();
                    case CHANGES -> change();
                }
            }

            return new Progress(status, used);
        }

        private void aggregate() {
            if (rows.hasNext()) {
                var amount = rows.next();
                try {
                    totals.merge(
                            new AirClaim(flow == Flow.INPUT ? amount.pressure() : 0, amount.selector()),
                            Math.multiplyExact(amount.air(), instances),
                            Math::addExact);
                } catch (ArithmeticException overflow) {
                    status = Status.REJECTED;
                }
            } else if (declarations.hasNext()) {
                var data = declarations.next();
                rows = (flow == Flow.INPUT ? data.inputs() : data.outputs()).iterator();
            } else if (totals.isEmpty()) {
                ready();
            } else {
                stage = Stage.HATCHES;
            }
        }

        private void captureHatch() {
            CompressedAirHatch hatch;
            String hatchSelector = "";
            if (suppliedHatches != null) {
                if (!suppliedHatches.hasNext()) {
                    finishCapture();
                    return;
                }
                hatch = suppliedHatches.next();
            } else {
                if (positions == null) {
                    var registered = flow == Flow.INPUT ? MachineRegistries.COMPRESSED_AIR_INPUT : MachineRegistries.COMPRESSED_AIR_OUTPUT;
                    if (registered == null) {
                        status = Status.REJECTED;
                    } else {
                        block = registered.get();
                        positions = source.indexedComponentCandidates(block);
                    }
                    return;
                }
                if (!positions.hasNext()) {
                    finishCapture();
                    return;
                }
                var position = positions.next().orElse(null);
                if (position == null) {
                    return;
                }
                var chunk = source.level().getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
                if (chunk == null || !chunk.getBlockState(position).is(block) || !(chunk.getBlockEntity(position) instanceof CompressedAirHatch candidate)) {
                    return;
                }
                hatch = candidate;
                hatchSelector = source.componentSelector(position);
            }
            if (!distinct.add(hatch)) {
                return;
            }
            stocks.add(new AirStock(hatch, this, stocks.size(), hatchSelector));
        }

        private void finishCapture() {
            restartAllocation();
        }

        private void changed(AirStock stock) {
            if (!closed && status == Status.PENDING && !stock.dirty) {
                stock.dirty = true;
                dirtyStocks.addLast(stock);
            }
        }

        private void refreshStock() {
            var stock = dirtyStocks.removeFirst();
            stock.dirty = false;
            long allocated = stock.allocationGeneration == allocationGeneration ? (long) stock.before - stock.remaining : 0;
            boolean snapshotChanged = stock.capture();
            if (stock.allocationGeneration == allocationGeneration) {
                // Keep planned debits while updating the amount available to later
                // pressure claims. Use long because a live reduction can put the
                // refreshed remainder below the int air value.
                stock.remaining = (long) stock.before - allocated;
            }
            if (snapshotChanged && stage == Stage.ALLOCATE && remaining > 0 && cursor > stock.index) {
                // Finish the forward scan before revisiting changed endpoints. Every
                // later refill can schedule another pass without starving later hatches.
                retryCursor = retryCursor < 0 ? stock.index : Math.min(retryCursor, stock.index);
            }
        }

        private void restartAllocation() {
            changes.clear();
            pressureUses.clear();
            plannedOutputChanges.clear();
            // Lazily restore each stock when visited; a change never rescans all hatches
            // just to reset their detached remaining amounts.
            allocationGeneration++;
            cursor = 0;
            retryCursor = -1;
            claims = totals.entrySet().iterator();
            stage = Stage.CLAIM;
        }

        private void nextClaim() {
            if (claims.hasNext()) {
                var claim = claims.next();
                pressure = claim.getKey().pressure();
                selector = claim.getKey().selector();
                remaining = claim.getValue();
                cursor = 0;
                retryCursor = -1;
                stage = Stage.ALLOCATE;
            } else {
                cursor = 0;
                if (flow == Flow.INPUT) {
                    stage = Stage.CHANGES;
                } else {
                    ready();
                }
            }
        }

        private void allocate() {
            if (remaining > 0 && cursor == stocks.size() && retryCursor >= 0) {
                cursor = retryCursor;
                retryCursor = -1;
            }
            if (remaining == 0) {
                stage = Stage.CLAIM;
            } else if (cursor == stocks.size()) {
                // A later queued refresh may still make a visited endpoint usable.
                if (dirtyStocks.isEmpty()) {
                    status = Status.REJECTED;
                }
            } else {
                var stock = stocks.get(cursor++);
                if (!stock.current || stock.volume <= 0 || !selector.equals(stock.selector)) {
                    return;
                }
                if (flow == Flow.OUTPUT) {
                    var changeIndex = plannedOutputChanges.get(stock.hatch);
                    int planned = changeIndex == null ? 0 : changes.get(changeIndex).delta();
                    int accepted = (int) Math.min(remaining, Math.max(0L, (long) stock.outputSpace - planned));
                    if (accepted > 0) {
                        // Revisited capacity extends the same physical reservation.
                        var change = new AirChange(stock.hatch, stock.before, stock.volume, planned + accepted);
                        if (changeIndex == null) {
                            plannedOutputChanges.put(stock.hatch, changes.size());
                            changes.add(change);
                        } else {
                            changes.set(changeIndex, change);
                        }
                        remaining -= accepted;
                    }
                } else if (stock.remaining(allocationGeneration) > 0 && stock.remaining / (float) stock.volume >= pressure) {
                    int used = (int) Math.min(stock.remaining, remaining);
                    pressureUses.add(new PressureUse(stock.hatch, pressure, stock.before - stock.remaining, used));
                    stock.remaining -= used;
                    remaining -= used;
                }
            }
        }

        private void change() {
            if (cursor == stocks.size()) {
                ready();
            } else {
                var stock = stocks.get(cursor++);
                long left = stock.remaining(allocationGeneration);
                if (stock.before != left) {
                    changes.add(new AirChange(stock.hatch, stock.before, stock.volume, Math.toIntExact(left - stock.before)));
                }
            }
        }

        private void ready() {
            selected = new Batch(List.copyOf(changes), List.copyOf(pressureUses));
            status = Status.READY;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                stocks.forEach(stock -> stock.observation.close());
                stocks.clear();
                dirtyStocks.clear();
                changes.clear();
                pressureUses.clear();
                distinct.clear();
                plannedOutputChanges.clear();
                retryCursor = -1;
                totals.clear();
            }
        }

        /** Completed detached test seam; production binds with prepared(fresh). */
        PreparedRecipeResource selection() {
            return status == Status.READY && selected.current() ? selected : null;
        }

        /**
         * Fresh local witness seam; production additionally fences the source ticket.
         */
        PreparedRecipeResource rebindSelection() {
            return !closed && status == Status.READY && selected != null ? selected.rebind() : null;
        }

        @Override
        public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
            if (closed || source == null || !source.canRebindPreparation(ticket)) {
                return null;
            }
            var rebound = rebindSelection();
            return rebound instanceof Batch batch && source.canRebindPreparation(ticket) && batch.current() ? batch
                    .bind(ticket) : null;
        }

        @Override
        public boolean searchCurrent(RecipeExecutionTicket ticket) {
            // Search scopes own catalog/owner validity. Rechecking this detached air
            // witness grants no same-tick authority and must not reselect endpoints.
            return status == Status.READY && selected != null && selected.current();
        }
    }

    private record AirChange(CompressedAirHatch hatch, int before, int volume, int delta) {

        private boolean current() {
            return hatch.current() && hatch.air() == before && hatch.volume() == volume && (delta < 0 || hatch.outputSpace() >= delta);
        }

        private AirChange rebound() {
            if (!hatch.current()) {
                return null;
            }
            int air = hatch.air();
            int currentVolume = hatch.volume();
            long after = (long) air + delta;
            if (currentVolume <= 0 || after < Integer.MIN_VALUE || after > Integer.MAX_VALUE || delta < 0 && after < 0 || delta > 0 && hatch.outputSpace() < delta) {
                return null;
            }
            var fresh = new AirChange(hatch, air, currentVolume, delta);
            return fresh.current() ? fresh : null;
        }
    }

    private record PressureUse(CompressedAirHatch hatch, float pressure, long priorUsed, int amount) {

        private boolean fundedBy(AirChange fresh) {
            long available = (long) fresh.before() - priorUsed;
            return hatch == fresh.hatch() && fresh.volume() > 0 && available >= amount && available / (float) fresh.volume() >= pressure;
        }
    }

    private static final class Batch implements PreparedRecipeResource {

        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
        private final List<AirChange> changes;
        private final List<PressureUse> pressureUses;
        private boolean acquired;
        private boolean resolved;
        private boolean committed;

        private Batch(List<AirChange> changes, List<PressureUse> pressureUses) {
            this.changes = changes;
            this.pressureUses = pressureUses;
        }

        @Override
        public boolean current() {
            return !acquired && !resolved && changes.stream().allMatch(AirChange::current);
        }

        private PreparedRecipeResource bind(RecipeExecutionTicket ticket) {
            return new BoundBatch(this, ticket);
        }

        private Batch rebind() {
            if (acquired || resolved) {
                return null;
            }
            var current = new IdentityHashMap<CompressedAirHatch, AirChange>();
            var rebound = new ArrayList<AirChange>(changes.size());
            for (var change : changes) {
                var fresh = change.rebound();
                if (fresh == null || current.put(fresh.hatch(), fresh) != null) {
                    return null;
                }
                rebound.add(fresh);
            }
            for (var use : pressureUses) {
                var fresh = current.get(use.hatch());
                if (fresh == null || !use.fundedBy(fresh)) {
                    return null;
                }
            }
            var batch = new Batch(List.copyOf(rebound), pressureUses);
            return batch.current() ? batch : null;
        }

        @Override
        public void acquire() {
            acquireInternal();
        }

        private void acquireInternal() {
            if (acquired || resolved || !current()) {
                throw new IllegalStateException("Stale compressed-air output selection");
            }
            acquired = true;
            var phase = transaction.phase();
            for (var change : changes) {
                if (!change.current()) {
                    throw new IllegalStateException("Compressed-air pressure changed before acquisition");
                }
                phase.enlist(change.hatch().acquireAirChange(change.before(), change.volume(), change.delta()));
            }
        }

        @Override
        public void resolve(boolean commit) {
            if (resolved) {
                throw new IllegalStateException("Compressed-air output selection already resolved");
            }
            try {
                transaction.resolve(commit);
            } finally {
                resolved = true;
                committed = commit;
            }
        }

        @Override
        public void publish() {
            if (!resolved) {
                throw new IllegalStateException("Unresolved compressed-air output selection");
            }
            if (committed) {
                changes.forEach(change -> change.hatch().publishAirChange());
            }
        }
    }

    private static final class BoundBatch implements PreparedRecipeResource {

        private final Batch selected;
        private final RecipeExecutionTicket ticket;

        private BoundBatch(Batch selected, RecipeExecutionTicket ticket) {
            this.selected = selected;
            this.ticket = ticket;
        }

        @Override
        public boolean current() {
            return selected.current() && ticket.sameTickStampCurrent();
        }

        @Override
        public void acquire() {
            if (!current()) {
                throw new IllegalStateException("Stale compressed-air output selection");
            }
            selected.acquireInternal();
        }

        @Override
        public void resolve(boolean commit) {
            selected.resolve(commit);
        }

        @Override
        public void publish() {
            selected.publish();
        }
    }
}
