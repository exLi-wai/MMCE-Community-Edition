package com.lw.modularmachine.machine.recipe.resource.environment;

import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/** Main-thread condition witnesses; no lease or paid state is created here. */
public final class EnvironmentConditionPlanning implements ConditionRecipeExecution.Planning {

    private final RecipeExecutionTicket source;
    private Iterator<EnvironmentRecipeData> declarations;
    private final LinkedHashSet<EnvironmentRequirement> unique = new LinkedHashSet<>();
    private final List<EnvironmentRequirement> requirements = new ArrayList<>();
    private final List<Hatch> hatches = new ArrayList<>();
    private final List<Witness> selected = new ArrayList<>();
    private EnvironmentBiomeObservations observations = new EnvironmentBiomeObservations();
    private Iterator<EnvironmentRequirement> collecting = Collections.emptyIterator();
    private Iterator<Optional<BlockPos>> positions;
    private Status status = Status.PENDING;
    private boolean captured;
    private boolean closed;
    private boolean pause;
    private boolean unknownBiome;
    private boolean rowWeather;
    private int row;
    private int candidate;

    public EnvironmentConditionPlanning(RecipeExecutionTicket source, Iterator<EnvironmentRecipeData> declarations) {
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
            throw new IllegalArgumentException("Negative environment planning budget");
        }
        int used = 0;
        pause = false;
        while (!closed && status == Status.PENDING && used < budget && !pause) {
            used++;
            if (!observations.current()) {
                restartConditions();
            } else if (!captured) {
                capture();
            } else {
                check();
            }
        }

        return new Progress(status, used);
    }

    private void capture() {
        if (positions == null) {
            if (collecting.hasNext()) {
                var requirement = collecting.next();
                if (unique.add(requirement)) {
                    requirements.add(requirement);
                }
            } else if (declarations.hasNext()) {
                collecting = declarations.next().requirements().iterator();
            } else if (requirements.isEmpty()) {
                complete(Status.READY);
            } else {
                positions = source.indexedComponentCandidates(MachineRegistries.ENVIRONMENT_HATCH.get());
            }
            return;
        }
        if (!positions.hasNext()) {
            captured = true;
            if (hatches.isEmpty()) {
                complete(Status.REJECTED);
            }
            return;
        }
        positions.next().ifPresent(this::captureHatch);
    }

    private void captureHatch(BlockPos position) {
        var level = source.level();
        var chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
        if (chunk != null && chunk.getBlockState(position).is(MachineRegistries.ENVIRONMENT_HATCH.get())) {
            hatches.add(new Hatch(level, chunk, position.immutable(), chunk.getBlockEntity(position)));
        }
    }

    private void check() {
        if (row == requirements.size()) {
            if (witnessCurrent()) {
                complete(Status.READY);
            } else {
                restartConditions();
            }
            return;
        }
        var requirement = requirements.get(row);
        if (candidate == 0) {
            rowWeather = source.level().isRaining() || source.level().isThundering();
        } else if (requirement instanceof EnvironmentRequirement.Weather weather && weather.weather() == EnvironmentRequirement.Weather.Kind.SNOWING && rowWeather != (source.level().isRaining() || source.level().isThundering())) {
            candidate = 0;
            unknownBiome = false;
            return;
        }
        if (candidate == hatches.size()) {
            if (unknownBiome) {
                // A fuzzy-biome source may lie in an unloaded adjacent chunk. Do not
                // force-load it or turn unavailable evidence into a negative proof.
                candidate = 0;
                unknownBiome = false;
                pause = true;
            } else if (source.refreshForResourcePreparation().isEmpty()) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            } else if (observations.current()) {
                complete(Status.REJECTED);
            }
            return;
        }
        var hatch = hatches.get(candidate++);
        if (!hatch.current()) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }
        if (needsBiome(requirement) && !observations.watch(source.level(), hatch.position())) {
            unknownBiome = true;
            return;
        }
        if (EnvironmentRecipeExecution.matches(source.level(), hatch.position(), requirement)) {
            selected.add(new Witness(hatch, requirement));
            row++;
            candidate = 0;
            unknownBiome = false;
        } else if (!needsPosition(requirement)) {
            // A dimension, clock, moon or global weather condition has the same
            // result at every hatch. Its current false value is already conclusive.
            complete(Status.REJECTED);
        }
    }

    private static boolean needsBiome(EnvironmentRequirement requirement) {
        return requirement instanceof EnvironmentRequirement.Biome || requirement instanceof EnvironmentRequirement.Weather weather && weather.weather() == EnvironmentRequirement.Weather.Kind.SNOWING;
    }

    private static boolean needsPosition(EnvironmentRequirement requirement) {
        return needsBiome(requirement) || requirement instanceof EnvironmentRequirement.Altitude;
    }

    private void restartConditions() {
        observations.close();
        observations = new EnvironmentBiomeObservations();
        selected.clear();
        row = 0;
        candidate = 0;
        unknownBiome = false;
    }

    private void complete(Status result) {
        status = result;
        observations.close();
    }

    @Override
    public boolean missingHatch() {
        return captured && hatches.isEmpty() && !requirements.isEmpty();
    }

    int watchedBiomeSections() {
        return observations.watchedSections();
    }

    @Override
    public boolean witnessCurrent() {
        return !closed && observations.current() && selected.size() == requirements.size() && selected.stream().allMatch(Witness::current);
    }

    @Override
    public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
        return status == Status.READY && source.canRebindPreparation(ticket) && witnessCurrent() ? new Proof(ticket, List.copyOf(selected)) : null;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            observations.close();
            hatches.clear();
            selected.clear();
            requirements.clear();
            unique.clear();
            positions = null;
            collecting = Collections.emptyIterator();
            declarations = Collections.emptyIterator();
        }
    }

    private record Hatch(ServerLevel level, LevelChunk chunk, BlockPos position, BlockEntity identity) {

        private boolean current() {
            return level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4) == chunk && chunk.getBlockState(position).is(MachineRegistries.ENVIRONMENT_HATCH.get()) && chunk.getBlockEntity(position) == identity && (identity == null || !identity.isRemoved() && identity.getLevel() == level);
        }
    }

    private record Witness(Hatch hatch, EnvironmentRequirement requirement) {

        private boolean current() {
            return hatch.current() && (!needsBiome(requirement) || EnvironmentBiomeObservations.loaded(hatch.level(), hatch.position())) && EnvironmentRecipeExecution.matches(hatch.level(), hatch.position(), requirement);
        }
    }

    private static final class Proof implements PreparedRecipeResource {

        private final RecipeExecutionTicket ticket;
        private final List<Witness> witnesses;
        private boolean acquired;
        private boolean resolved;

        private Proof(RecipeExecutionTicket ticket, List<Witness> witnesses) {
            this.ticket = ticket;
            this.witnesses = witnesses;
        }

        @Override
        public boolean current() {
            return available() && ticket.dependenciesCurrent() && ticket.sameTickStampCurrent();
        }

        private boolean available() {
            return !acquired && !resolved && ticket.sameTickStampCurrent() && witnesses.stream().allMatch(Witness::current) && ticket.sameTickStampCurrent();
        }

        @Override
        public void acquire() {
            if (!available()) {
                throw new IllegalStateException("Environment condition witness is stale");
            }
            acquired = true;
        }

        @Override
        public void resolve(boolean commit) {
            if (resolved || commit && !acquired) {
                throw new IllegalStateException("Environment condition proof already resolved or unacquired");
            }
            resolved = true;
        }

        @Override
        public void publish() {}
    }
}
