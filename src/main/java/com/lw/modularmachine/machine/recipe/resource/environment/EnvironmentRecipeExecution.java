package com.lw.modularmachine.machine.recipe.resource.environment;

import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;

/** Main-thread environment proof; it neither reserves nor writes resources. */
public final class EnvironmentRecipeExecution {
  private EnvironmentRecipeExecution() {
  }

  public static void register() {
    RecipeResourceExecutionRegistry.registerPlannedStart(
        RecipeResourceDefinitions.ENVIRONMENT,
        input -> new ResourcePlanningSequence(List.of()),
        (ticket, data) -> new EnvironmentConditionPlanning(ticket, data.iterator()),
        new RecipeResourceExecution.Tick<>() {
          @Override
          public boolean required(EnvironmentRecipeData data) {
            return !data.requirements().isEmpty();
          }

          @Override
          public RecipeResourceExecution.TickResult prepare(StructureService.StructureSubject owner, List<RecipeResourceExecution.Run<EnvironmentRecipeData>> runs) {
            return prepareTick(owner, runs);
          }
        },
        (ticket, runs) -> {
          throw new IllegalStateException("Environment conditions cannot produce outputs");
        },
        (data, instances) -> data,
        EnvironmentRecipeExecution::validate);
  }

  private static void validate(EnvironmentRecipeData data, HolderLookup.Provider registries) {
    for (var requirement : data.requirements()) {
      if (requirement instanceof EnvironmentRequirement.Biome biome) {
        for (var id : biome.biomes()) {
          if (registries.lookupOrThrow(Registries.BIOME).get(ResourceKey.create(Registries.BIOME, id)).isEmpty()) {
            throw new IllegalArgumentException("Unknown environment biome: " + id);
          }
        }
      }
    }
  }

  public static EnvironmentConditionPlanning plan(RecipeExecutionTicket ticket, EnvironmentRecipeData data) {
    return new EnvironmentConditionPlanning(ticket, List.of(data).iterator());
  }

  private static RecipeResourceExecution.TickResult prepareTick(StructureService.StructureSubject owner, List<RecipeResourceExecution.Run<EnvironmentRecipeData>> runs) {
    var ticket = RecipeExecutionTicket.captureComponents(owner).orElse(null);
    if (ticket == null) {
      return RecipeResourceExecution.TickResult.failed(RecipeResourceExecution.TickStatus.STALE);
    }
    long now = ticket.level().getGameTime();
    var stamps = runs.stream().map(value -> new RunStamp(value.run().runId(), value.run().progress(), value.data()))
        .toList();
    var pending = TickOutputWork.forOwner(owner).visit(
        now,
        PendingEnvironment.class,
        runs.getFirst().run().runId(),
        previous -> previous.matches(ticket, stamps, now),
        () -> new PendingEnvironment(ticket, stamps, runs.stream().map(RecipeResourceExecution.Run::data).toList()));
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

  public static List<BlockPos> positions(RecipeExecutionTicket ticket) {
    return ticket.componentPositions(MachineRegistries.ENVIRONMENT_HATCH.get());
  }

  public static boolean matches(ServerLevel level, List<BlockPos> positions, EnvironmentRecipeData data) {
    for (var requirement : data.requirements()) {
      if (positions.stream().noneMatch(position -> matches(level, position, requirement))) {
        return false;
      }
    }
    return true;
  }

  static boolean matches(ServerLevel level, BlockPos position, EnvironmentRequirement requirement) {
    return switch (requirement) {
      case EnvironmentRequirement.Dimension dimension -> dimension.dimensions().contains(level.dimension().location());
      case EnvironmentRequirement.Biome biome -> EnvironmentBiomeObservations.loaded(level, position)
          && level.getBiome(position).unwrapKey().map(ResourceKey::location).filter(biome.biomes()::contains)
              .isPresent();
      case EnvironmentRequirement.Time time -> time.contains(level.getDayTime());
      case EnvironmentRequirement.MoonPhase moon -> level.isNight() && moon.moonphases().contains(level.getMoonPhase());
      case EnvironmentRequirement.Altitude altitude ->
        position.getY() >= altitude.begin() && position.getY() <= altitude.end();
      case EnvironmentRequirement.Weather weather -> switch (weather.weather()) {
        case SUNNY -> !level.isRaining() && !level.isThundering();
        case RAINING -> level.isRaining();
        case SNOWING -> (level.isRaining() || level.isThundering())
            && EnvironmentBiomeObservations.loaded(level, position)
            && level.getBiome(position).value().getPrecipitationAt(position) == Biome.Precipitation.SNOW;
        case THUNDERING -> level.isThundering();
      };
    };
  }

  private record RunStamp(UUID id, int progress, EnvironmentRecipeData data) {
  }

  private static final class PendingEnvironment implements TickOutputWork.Plan {
    private final RecipeExecutionTicket source;
    private final List<RunStamp> runs;
    private final EnvironmentConditionPlanning planning;
    private long checkedTick;

    private PendingEnvironment(RecipeExecutionTicket source, List<RunStamp> runs, List<EnvironmentRecipeData> declarations) {
      this.source = source;
      this.runs = runs;
      planning = new EnvironmentConditionPlanning(source, declarations.iterator());
      checkedTick = source.level().getGameTime();
    }

    private boolean matches(RecipeExecutionTicket fresh, List<RunStamp> current, long now) {
      return runs.equals(current)
          && source.canRebindPreparation(fresh)
          && (pending()
              || planning.status() == RecipeResourcePlanning.Status.READY
                  && planning.witnessCurrent()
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
