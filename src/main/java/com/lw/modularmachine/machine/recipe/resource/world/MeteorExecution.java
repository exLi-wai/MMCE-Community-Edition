package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.MeteorRecipeData;
import com.lw.modularmachine.api.recipe.MeteorRecipeData.Launch;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.CandidateRecipeResource;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class MeteorExecution {

    private MeteorExecution() {}

    public static void register() {
        RecipeResourceExecutionRegistry.register(
                RecipeResourceDefinitions.METEOR,
                input -> new OutputPlan(input.ticket(), input.data().output().stream().iterator(), input.instances()),
                inputs -> new Batch(List.of()),
                RecipeResourceExecution.noTick("Meteor launches are completion outputs"),
                (ticket, runs) -> new OutputPlan(
                        ticket,
                        runs.stream().flatMap(run -> run.data().output().stream()).iterator(),
                        1),
                MeteorRecipeData::scaled,
                (data, registries) -> {
                    if (!Mods.NEO_VITAE.isLoaded()) {
                        throw new IllegalArgumentException("Meteor output requires Neo Vitae");
                    }
                    var catalyst = data.output().orElseThrow().catalyst();
                    if (BuiltInRegistries.ITEM.getOptional(catalyst).filter(item -> item != Items.AIR).isEmpty()) {
                        throw new IllegalArgumentException("Unknown meteor catalyst: " + catalyst);
                    }
                });
    }

    public static RecipeSearchResource search(RecipeCatalog catalog) {
        return new CandidateRecipeResource<>(
                catalog,
                RecipeResourceDefinitions.METEOR,
                (ticket, data) -> true,
                (ticket, data) -> plan(ticket, data.output().stream().toList()));
    }

    static RecipeResourceExecution.Output plan(RecipeExecutionTicket ticket, List<Launch> launches) {
        return new OutputPlan(ticket, launches.iterator(), 1);
    }

    private static final class OutputPlan implements RecipeResourceExecution.Output {

        private final RecipeExecutionTicket source;
        private final Iterator<Launch> declarations;
        private final int instances;
        private final List<Launch> launches = new ArrayList<>();
        private final List<Placement> placements = new ArrayList<>();
        private final Set<MeteorHatch> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<MeteorHatch> watched = Collections.newSetFromMap(new IdentityHashMap<>());
        private final List<MeteorReadinessObservations> columns = new ArrayList<>();
        private final Set<BlockPos> columnPositions = new HashSet<>();
        private final Runnable readinessChanged = () -> this.dirty = true;
        private Status status = Status.PENDING;
        private Batch selected;
        private boolean aggregating = true;
        private long total;
        private Block block;
        private Iterator<Optional<BlockPos>> positions;
        private int launchIndex;
        private int needed;
        private boolean dirty;
        private boolean closed;

        private OutputPlan(RecipeExecutionTicket source, Iterator<Launch> declarations, int instances) {
            this.source = source;
            this.declarations = declarations;
            this.instances = instances;
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public Progress advance(int budget) {
            source.requireServerThread();
            if (budget < 0) {
                throw new IllegalArgumentException("Negative meteor output planning budget");
            }
            int used = 0;
            while (!closed && status == Status.PENDING && used < budget) {
                used++;
                if (aggregating) {
                    aggregate();
                } else if (dirty) {
                    restartSelection();
                } else {
                    select();
                }
            }

            return new Progress(status, used);
        }

        private void aggregate() {
            if (declarations.hasNext()) {
                var launch = declarations.next();
                long count = (long) launch.count() * instances;
                total += count;
                if (count > Launch.MAX_LAUNCHES || total > Launch.MAX_LAUNCHES) {
                    status = Status.REJECTED;
                } else {
                    launches.add(new Launch(launch.catalyst(), (int) count, launch.selector()));
                }
                return;
            }
            aggregating = false;
            if (launches.isEmpty()) {
                ready();
            } else if (MachineRegistries.METEOR_OUTPUT == null) {
                status = Status.REJECTED;
            } else {
                block = MachineRegistries.METEOR_OUTPUT.get();
                restartSelection();
            }
        }

        private void restartSelection() {
            unwatch();
            dirty = false;
            placements.clear();
            distinct.clear();
            launchIndex = 0;
            nextLaunch();
        }

        private void select() {
            if (!positions.hasNext()) {
                status = Status.REJECTED;
                unwatch();
                return;
            }
            positions.next().ifPresent(this::selectAt);
        }

        private void selectAt(BlockPos position) {
            var launch = launches.get(launchIndex);
            if (!launch.selector().equals(source.componentSelector(position))) {
                return;
            }
            // The address must be watched even when its hatch/chunk is currently absent.
            if (columnPositions.add(position.immutable())) {
                columns.add(MeteorReadinessObservations.watch(source.level(), position, readinessChanged));
            }
            var chunk = source.level().getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            if (chunk != null && chunk.getBlockState(position).is(block) && chunk.getBlockEntity(position) instanceof MeteorHatch hatch) {
                if (watched.add(hatch)) {
                    hatch.watchReadiness(readinessChanged);
                }
                if (!distinct.contains(hatch) && hatch.current() && hatch.available(launch.catalyst())) {
                    distinct.add(hatch);
                    placements.add(new Placement(hatch, launch.catalyst(), position.immutable(), launch.selector()));
                    if (--needed == 0) {
                        if (++launchIndex == launches.size()) {
                            ready();
                        } else {
                            nextLaunch();
                        }
                    }
                }
            }
        }

        private void nextLaunch() {
            needed = launches.get(launchIndex).count();
            positions = source.indexedComponentCandidates(block);
        }

        private void ready() {
            selected = new Batch(placements);
            status = Status.READY;
            unwatch();
        }

        private void unwatch() {
            watched.forEach(hatch -> hatch.unwatchReadiness(readinessChanged));
            watched.clear();
            columns.forEach(MeteorReadinessObservations::close);
            columns.clear();
            columnPositions.clear();
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                unwatch();
                positions = null;
                placements.clear();
                distinct.clear();
            }
        }

        @Override
        public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
            return !closed && status == Status.READY && selected != null && source.canRebindPreparation(ticket) && selected.current() ? selected.bind(ticket) : null;
        }
    }

    private record Placement(MeteorHatch hatch, ResourceLocation catalyst, BlockPos position, String selector) {

        private boolean current() {
            return hatch.current() && hatch.available(catalyst);
        }
    }

    private static final class Batch implements PreparedRecipeResource {

        private final List<Placement> placements;
        private final RecipeResourceTransaction transaction = new RecipeResourceTransaction();
        private boolean acquired;
        private boolean resolved;
        private boolean committed;

        private Batch(List<Placement> placements) {
            this.placements = List.copyOf(placements);
        }

        public boolean current() {
            return !acquired && !resolved && placements.stream().allMatch(Placement::current);
        }

        private PreparedRecipeResource bind(RecipeExecutionTicket ticket) {
            return new BoundBatch(new Batch(placements), ticket);
        }

        @Override
        public void acquire() {
            if (acquired || resolved || !current()) {
                throw new IllegalStateException("Stale meteor output selection");
            }
            acquired = true;
            var phase = transaction.phase();
            placements.forEach(placement -> phase.enlist(placement.hatch().acquire(placement.catalyst())));
        }

        @Override
        public void resolve(boolean commit) {
            if (resolved) {
                throw new IllegalStateException("Meteor output selection already resolved");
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
                throw new IllegalStateException("Unresolved meteor output selection");
            }
            if (committed) {
                placements.forEach(placement -> placement.hatch().publishLaunch());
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
            return bindingCurrent() && ticket.dependenciesCurrent() && selected.current();
        }

        private boolean bindingCurrent() {
            return ticket.sameTickStampCurrent() && selected.placements.stream()
                    .allMatch(placement -> placement.selector().equals(ticket.componentSelector(placement.position())));
        }

        @Override
        public void acquire() {
            // Native output slots are already reserved by this transaction. Recheck the
            // owner, selector and physical launch sites without re-entering those slots.
            if (!bindingCurrent()) {
                throw new IllegalStateException("Stale meteor output selection");
            }
            selected.acquire();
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
