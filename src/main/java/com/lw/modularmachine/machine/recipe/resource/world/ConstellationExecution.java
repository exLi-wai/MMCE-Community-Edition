package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightHatch;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.Mods;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class ConstellationExecution {
  private ConstellationExecution() {
  }

  public static void register() {
    RecipeResourceExecutionRegistry.registerPlannedStart(
        RecipeResourceDefinitions.CONSTELLATION,
        input -> new ResourcePlanningSequence(List.of()),
        (ticket, data) -> new ConstellationConditionPlanning(ticket, data.iterator()),
        new RecipeResourceExecution.Tick<>() {
          @Override
          public boolean required(ConstellationRecipeData data) {
            return !data.active().isEmpty();
          }

          @Override
          public RecipeResourceExecution.TickResult prepare(StructureService.StructureSubject owner, List<RecipeResourceExecution.Run<ConstellationRecipeData>> runs) {
            return prepareTick(owner, runs);
          }
        },
        (ticket, runs) -> {
          throw new IllegalStateException("Constellation conditions have no outputs");
        },
        (data, instances) -> data,
        (data, registries) -> {
          if (!Mods.ASTRAL_SORCERY.isLoaded()) {
            throw new IllegalArgumentException("Constellation conditions require Astral Sorcery");
          }
          data.active().forEach(id -> {
            if (StarlightHatch.constellation(id) == null) {
              throw new IllegalArgumentException("Unknown constellation: " + id);
            }
          });
        });
  }

  public static RecipeSearchResource search(RecipeCatalog catalog) {
    var entries = catalog.recipes().candidates().stream()
        .map(candidate -> new RequiredInputIndex.RecipeInputs<String>(candidate.id(), List.of())).toList();
    var query = new RequiredInputQuery<>(new RequiredInputIndex<>(entries), Set.of());
    return (ticket, resources) -> new RecipeSearchResource.Captured() {
      @Override
      public ResourceInputQuery inputs() {
        return query;
      }

      @Override
      public RecipeResourcePlanning planInput(String recipeId, MachineRecipe definition) {
        return plan(ticket, definition.resourceData().get(RecipeResourceDefinitions.CONSTELLATION));
      }

      @Override
      public boolean inputCurrent(String recipeId, MachineRecipe definition, RecipeResourcePlanning plan) {
        return plan instanceof ConstellationConditionPlanning selected && selected.searchCurrent(ticket);
      }

      @Override
      public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
        return new ResourcePlanningSequence(List.of());
      }
    };
  }

  public static ConstellationConditionPlanning plan(RecipeExecutionTicket ticket, ConstellationRecipeData data) {
    return new ConstellationConditionPlanning(ticket, List.of(data).iterator());
  }

  private static RecipeResourceExecution.TickResult prepareTick(StructureService.StructureSubject owner, List<RecipeResourceExecution.Run<ConstellationRecipeData>> runs) {
    var ticket = RecipeExecutionTicket.captureComponents(owner).orElse(null);
    if (ticket == null) {
      return RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.STALE);
    }
    long now = ticket.level().getGameTime();
    var stamps = runs.stream().map(run -> new RunStamp(run.run().runId(), run.run().progress(), run.data())).toList();
    var pending = TickOutputWork.forOwner(owner).visit(
        now,
        PendingConstellation.class,
        runs.getFirst().run().runId(),
        previous -> previous.matches(ticket, stamps, now),
        () -> new PendingConstellation(ticket, stamps));
    if (pending.planning.status() == RecipeResourcePlanning.Status.PENDING) {
      return RecipeResourceExecution.TickResult.pending();
    }
    if (pending.planning.missingHatch()) {
      return RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.MISSING_INPUT);
    }
    if (pending.planning.status() == RecipeResourcePlanning.Status.REJECTED) {
      return RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.INSUFFICIENT);
    }
    var proof = pending.planning.prepared(ticket);

    return proof == null ? RecipeResourceExecution.TickResult
        .failed(RecipeResourceExecution.TickStatus.STALE) : RecipeResourceExecution.TickResult.ready(proof);
  }

  private record RunStamp(UUID id, int progress, ConstellationRecipeData data) {
  }

  private static final class PendingConstellation implements TickOutputWork.Plan {
    private final RecipeExecutionTicket source;
    private final List<RunStamp> runs;
    private final ConstellationConditionPlanning planning;
    private long checkedTick;

    private PendingConstellation(RecipeExecutionTicket source, List<RunStamp> runs) {
      this.source = source;
      this.runs = runs;
      planning = new ConstellationConditionPlanning(source, runs.stream().map(RunStamp::data).iterator());
      checkedTick = source.level().getGameTime();
    }

    private boolean matches(RecipeExecutionTicket fresh, List<RunStamp> current, long now) {
      return runs.equals(current)
          && source.canRebindPreparation(fresh)
          && (pending()
              || planning.status() == RecipeResourcePlanning.Status.READY && planning.witnessCurrent()
              || checkedTick == now);
    }

    @Override
    public int advance(int budget) {
      checkedTick = source.level().getGameTime();
      return planning.advance(budget).workUsed();
    }

    @Override
    public boolean pending() {
      return planning.status() == RecipeResourcePlanning.Status.PENDING;
    }

    @Override
    public void close() {
      planning.close();
    }
  }
}
