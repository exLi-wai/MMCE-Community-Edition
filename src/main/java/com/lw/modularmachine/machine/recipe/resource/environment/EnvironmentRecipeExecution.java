package com.lw.modularmachine.machine.recipe.resource.environment;

import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.ConditionRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;

import java.util.List;

/** Main-thread environment proof; it neither reserves nor writes resources. */
public final class EnvironmentRecipeExecution {

    private EnvironmentRecipeExecution() {}

    public static void register() {
        ConditionRecipeExecution.register(
                RecipeResourceDefinitions.ENVIRONMENT,
                EnvironmentConditionPlanning::new,
                "Environment conditions cannot produce outputs",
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
            case EnvironmentRequirement.Biome biome -> EnvironmentBiomeObservations.loaded(level, position) && level.getBiome(position).unwrapKey().map(ResourceKey::location).filter(biome.biomes()::contains)
                    .isPresent();
            case EnvironmentRequirement.Time time -> time.contains(level.getDayTime());
            case EnvironmentRequirement.MoonPhase moon -> level.isNight() && moon.moonphases().contains(level.getMoonPhase());
            case EnvironmentRequirement.Altitude altitude -> position.getY() >= altitude.begin() && position.getY() <= altitude.end();
            case EnvironmentRequirement.Weather weather -> switch (weather.weather()) {
                case SUNNY -> !level.isRaining() && !level.isThundering();
                case RAINING -> level.isRaining();
                case SNOWING -> (level.isRaining() || level.isThundering()) && EnvironmentBiomeObservations.loaded(level, position) && level.getBiome(position).value().getPrecipitationAt(position) == Biome.Precipitation.SNOW;
                case THUNDERING -> level.isThundering();
            };
        };
    }
}
