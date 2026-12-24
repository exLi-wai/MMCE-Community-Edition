package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData.Condition;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.ConditionRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Budgeted celestial conditions sharing a physical hatch witness per selector.
 */
public final class ConstellationConditionPlanning implements ConditionRecipeExecution.Planning {

    private final RecipeExecutionTicket source;
    private Iterator<ConstellationRecipeData> declarations;
    private final LinkedHashSet<Condition> unique = new LinkedHashSet<>();
    private final List<Condition> active = new ArrayList<>();
    private Iterator<Condition> collecting = Collections.emptyIterator();
    private Iterator<Optional<BlockPos>> positions;
    private final Map<String, Hatch> hatches = new LinkedHashMap<>();
    private Status status = Status.PENDING;
    private int row;
    private boolean collected;
    private boolean missingHatch;
    private boolean closed;

    ConstellationConditionPlanning(RecipeExecutionTicket source, Iterator<ConstellationRecipeData> declarations) {
        this.source = source;
        this.declarations = declarations;
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int budget) {
        source.requireServerThread();
        if (budget < 0) {
            throw new IllegalArgumentException("Negative constellation planning budget");
        }
        int used = 0;
        while (!closed && status == Status.PENDING && used < budget) {
            used++;
            if (!collected) {
                collect();
            } else {
                check();
            }
        }

        return new Progress(status, used);
    }

    private void collect() {
        if (collecting.hasNext()) {
            var id = collecting.next();
            if (unique.add(id)) {
                active.add(id);
            }
        } else if (declarations.hasNext()) {
            collecting = declarations.next().conditions().iterator();
        } else if (active.isEmpty()) {
            status = Status.READY;
        } else if (MachineRegistries.CONSTELLATION == null) {
            rejectMissingHatch();
        } else {
            collected = true;
        }
    }

    private void captureHatch(String selector) {
        if (positions == null) {
            positions = source.indexedComponentCandidates(MachineRegistries.CONSTELLATION.get());
        }
        if (!positions.hasNext()) {
            rejectMissingHatch();
            return;
        }
        var position = positions.next().orElse(null);
        if (position == null || !selector.equals(source.componentSelector(position))) {
            return;
        }
        var level = source.level();
        var chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
        if (chunk != null && chunk.getBlockState(position).is(MachineRegistries.CONSTELLATION.get())) {
            hatches.put(selector, new Hatch(level, chunk, position.immutable(), chunk.getBlockEntity(position)));
            positions = null;
        }
    }

    private void rejectMissingHatch() {
        if (source.refreshForResourcePreparation().isEmpty()) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        missingHatch = true;
        status = Status.REJECTED;
    }

    private void check() {
        if (row == active.size()) {
            if (witnessCurrent()) {
                status = Status.READY;
            } else {
                row = 0;
            }
        } else {
            var condition = active.get(row);
            var hatch = hatches.get(condition.selector());
            if (hatch == null) {
                captureHatch(condition.selector());
            } else if (!hatch.current() || !condition.selector().equals(source.componentSelector(hatch.position()))) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            } else if (StarlightComponent.active(source.level(), condition.constellation())) {
                row++;
            } else if (source.refreshForResourcePreparation().isEmpty()) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            } else {
                status = Status.REJECTED;
            }
        }
    }

    @Override
    public boolean missingHatch() {
        return missingHatch;
    }

    @Override
    public boolean witnessCurrent() {
        return !closed && row == active.size() && witnessesCurrent(source, hatches, active);
    }

    @Override
    public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
        return status == Status.READY && source.canRebindPreparation(ticket) && witnessCurrent() ? new Proof(ticket, Map.copyOf(hatches), List.copyOf(active)) : null;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            hatches.clear();
            positions = null;
            collecting = Collections.emptyIterator();
            declarations = Collections.emptyIterator();
            unique.clear();
            active.clear();
        }
    }

    private static boolean witnessesCurrent(RecipeExecutionTicket ticket, Map<String, Hatch> hatches, List<Condition> conditions) {
        return conditions.stream().allMatch(condition -> {
            var hatch = hatches.get(condition.selector());
            return hatch != null && hatch.current() && condition.selector().equals(ticket.componentSelector(hatch.position())) && StarlightComponent.active(ticket.level(), condition.constellation());
        });
    }

    private record Hatch(ServerLevel level, LevelChunk chunk, BlockPos position, BlockEntity identity) {

        private boolean current() {
            return level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4) == chunk && chunk.getBlockState(position).is(MachineRegistries.CONSTELLATION.get()) && chunk.getBlockEntity(position) == identity && (identity == null || !identity.isRemoved() && identity.getLevel() == level);
        }
    }

    private static final class Proof implements PreparedRecipeResource {

        private final RecipeExecutionTicket ticket;
        private final Map<String, Hatch> hatches;
        private final List<Condition> active;
        private boolean acquired;
        private boolean resolved;

        private Proof(RecipeExecutionTicket ticket, Map<String, Hatch> hatches, List<Condition> active) {
            this.ticket = ticket;
            this.hatches = hatches;
            this.active = active;
        }

        @Override
        public boolean current() {
            return !acquired && !resolved && ticket.sameTickStampCurrent() && ticket.dependenciesCurrent() && witnessesCurrent(ticket, hatches, active) && ticket.sameTickStampCurrent();
        }

        @Override
        public void acquire() {
            // Full dependency preflight precedes every participant's acquisition.
            // Keep structure predicates outside the critical section.
            if (acquired || resolved || !ticket.sameTickStampCurrent() || !witnessesCurrent(ticket, hatches, active)) {
                throw new IllegalStateException("Constellation condition witness is stale");
            }
            acquired = true;
        }

        @Override
        public void resolve(boolean commit) {
            if (resolved || commit && !acquired) {
                throw new IllegalStateException("Constellation condition proof already resolved or unacquired");
            }
            resolved = true;
        }
    }
}
