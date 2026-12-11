package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.ConstellationRecipeData;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightHatch;
import com.lw.modularmachine.machine.recipe.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.registry.MachineRegistries;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Budgeted, read-only celestial conditions sharing one physical hatch witness.
 */
public final class ConstellationConditionPlanning implements RecipeResourceExecution.Output {
  private final RecipeExecutionTicket source;
  private Iterator<ConstellationRecipeData> declarations;
  private final LinkedHashSet<ResourceLocation> unique = new LinkedHashSet<>();
  private final List<ResourceLocation> active = new ArrayList<>();
  private Iterator<ResourceLocation> collecting = Collections.emptyIterator();
  private Iterator<BlockPos> positions;
  private Hatch hatch;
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
      } else if (hatch == null) {
        captureHatch();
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
      collecting = declarations.next().active().iterator();
    } else if (active.isEmpty()) {
      status = Status.READY;
    } else if (MachineRegistries.CONSTELLATION == null) {
      rejectMissingHatch();
    } else {
      collected = true;
      positions = source.componentPositionCandidates(MachineRegistries.CONSTELLATION.get());
    }
  }

  private void captureHatch() {
    if (!positions.hasNext()) {
      rejectMissingHatch();
      return;
    }
    var position = positions.next();
    var level = source.level();
    var chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
    if (chunk != null && chunk.getBlockState(position).is(MachineRegistries.CONSTELLATION.get())) {
      hatch = new Hatch(level, chunk, position.immutable(), chunk.getBlockEntity(position));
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
    if (!hatch.current()) {
      throw new UpgradeRecipeCheckHandlers.StaleException();
    }
    if (row == active.size()) {
      if (witnessCurrent()) {
        status = Status.READY;
      } else {
        row = 0;
      }
    } else if (StarlightHatch.active(source.level(), active.get(row++))) {
      // Each native registry condition is checked once after duplicate merging.
    } else if (source.refreshForResourcePreparation().isEmpty()) {
      throw new UpgradeRecipeCheckHandlers.StaleException();
    } else {
      status = Status.REJECTED;
    }
  }

  public boolean missingHatch() {
    return missingHatch;
  }

  public boolean witnessCurrent() {
    return !closed
        && row == active.size()
        && (active.isEmpty() || hatch != null && hatch.current())
        && active.stream().allMatch(id -> StarlightHatch.active(source.level(), id));
  }

  @Override
  public boolean searchCurrent(RecipeExecutionTicket ticket) {
    return status == Status.READY && witnessCurrent();
  }

  @Override
  public PreparedRecipeResource prepared(RecipeExecutionTicket ticket) {
    return status == Status.READY
        && source.canRebindPreparation(ticket)
        && witnessCurrent() ? new Proof(ticket, hatch, List.copyOf(active)) : null;
  }

  @Override
  public void close() {
    if (!closed) {
      closed = true;
      hatch = null;
      positions = null;
      collecting = Collections.emptyIterator();
      declarations = Collections.emptyIterator();
      unique.clear();
      active.clear();
    }
  }

  private record Hatch(ServerLevel level, LevelChunk chunk, BlockPos position, BlockEntity identity) {
    private boolean current() {
      return level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4) == chunk
          && chunk.getBlockState(position).is(MachineRegistries.CONSTELLATION.get())
          && chunk.getBlockEntity(position) == identity
          && (identity == null || !identity.isRemoved() && identity.getLevel() == level);
    }
  }

  private static final class Proof implements PreparedRecipeResource {
    private final RecipeExecutionTicket ticket;
    private final Hatch hatch;
    private final List<ResourceLocation> active;
    private boolean acquired;
    private boolean resolved;

    private Proof(RecipeExecutionTicket ticket, Hatch hatch, List<ResourceLocation> active) {
      this.ticket = ticket;
      this.hatch = hatch;
      this.active = active;
    }

    @Override
    public boolean current() {
      return !acquired
          && !resolved
          && ticket.sameTickStampCurrent()
          && ticket.dependenciesCurrent()
          && (active.isEmpty() || hatch != null && hatch.current())
          && active.stream().allMatch(id -> StarlightHatch.active(ticket.level(), id))
          && ticket.sameTickStampCurrent();
    }

    @Override
    public void acquire() {
      // Full dependency preflight precedes every participant's acquisition.
      // Keep structure predicates outside the critical section.
      if (acquired
          || resolved
          || !ticket.sameTickStampCurrent()
          || !active.isEmpty() && (hatch == null || !hatch.current())
          || !active.stream().allMatch(id -> StarlightHatch.active(ticket.level(), id))) {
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
