package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.buffered.BufferedRecipeResources;
import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentConditionPlanning;
import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedRecipeResources;
import com.lw.modularmachine.machine.recipe.resource.pneumatic.CompressedAirRecipeExecution;
import com.lw.modularmachine.machine.recipe.resource.world.ConstellationConditionPlanning;
import com.lw.modularmachine.machine.recipe.resource.world.ConstellationExecution;
import com.lw.modularmachine.machine.recipe.resource.world.MeteorExecution;
import com.lw.modularmachine.machine.recipe.resource.world.WorldPoolResources;
import com.lw.modularmachine.machine.recipe.search.builtin.ChemicalRecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.builtin.EnergyRecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.builtin.FluidRecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.builtin.ItemPaymentSearchResource;

import net.minecraft.resources.ResourceLocation;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Internal Java registration, frozen before the first catalog is compiled. */
public final class RecipeSearchResourceRegistry {

    private static final Map<ResourceLocation, Factory> FACTORIES = new LinkedHashMap<>();
    private static final Set<ResourceLocation> BUILT_INS;
    private static List<Registration> frozen;

    static {
        register(ResourceLocation.fromNamespaceAndPath("mmcece", "item"), ItemPaymentSearchResource::new);
        register(ResourceLocation.fromNamespaceAndPath("mmcece", "fluid"), FluidRecipeSearchResource::new);
        register(ResourceLocation.fromNamespaceAndPath("mmcece", "chemical"), ChemicalRecipeSearchResource::new);
        register(ResourceLocation.fromNamespaceAndPath("mmcece", "energy"), EnergyRecipeSearchResource::new);
        register(
                RecipeResourceDefinitions.ENVIRONMENT,
                CandidateRecipeResource.condition(
                        RecipeResourceDefinitions.ENVIRONMENT,
                        EnvironmentConditionPlanning.class,
                        EnvironmentRecipeExecution::plan));
        register(RecipeResourceDefinitions.AURA_WORLD, WorldPoolResources.AURA::search);
        register(RecipeResourceDefinitions.WILL, WorldPoolResources.WILL::search);
        register(RecipeResourceDefinitions.VIS, WorldPoolResources.VIS::search);
        register(RecipeResourceDefinitions.FLUX, WorldPoolResources.FLUX::search);
        register(RecipeResourceDefinitions.METEOR, MeteorExecution::search);
        register(RecipeResourceDefinitions.ESSENTIA, KeyedRecipeResources.ESSENTIA::search);
        register(RecipeResourceDefinitions.STARLIGHT, KeyedRecipeResources.STARLIGHT::search);
        register(
                RecipeResourceDefinitions.CONSTELLATION,
                CandidateRecipeResource.condition(
                        RecipeResourceDefinitions.CONSTELLATION,
                        ConstellationConditionPlanning.class,
                        ConstellationExecution::plan));
        register(RecipeResourceDefinitions.LIFE_ESSENCE, BufferedRecipeResources.LIFE_ESSENCE::search);
        register(RecipeResourceDefinitions.LASER, BufferedRecipeResources.LASER::search);
        register(RecipeResourceDefinitions.EMBER, BufferedRecipeResources.EMBER::search);
        register(RecipeResourceDefinitions.MANA, BufferedRecipeResources.MANA::search);
        register(RecipeResourceDefinitions.AURA, BufferedRecipeResources.AURA::search);
        register(RecipeResourceDefinitions.HEAT, BufferedRecipeResources.HEAT::search);
        register(
                RecipeResourceDefinitions.COMPRESSED_AIR,
                catalog -> CandidateRecipeResource.planned(
                        catalog,
                        RecipeResourceDefinitions.COMPRESSED_AIR,
                        data -> true,
                        RecipeResourceExecution.Output.class,
                        CompressedAirRecipeExecution::searchInputs,
                        CompressedAirRecipeExecution::searchOutputs));
        BUILT_INS = Set.copyOf(FACTORIES.keySet());
    }

    private RecipeSearchResourceRegistry() {}

    @FunctionalInterface
    public interface Factory {

        /**
         * Compile immutable data only. The supplied catalog has no live authority;
         * published views share this strategy, while each capture owns its mutable
         * state.
         */
        RecipeSearchResource compile(RecipeCatalog catalog);
    }

    private record Registration(ResourceLocation id, Factory factory) {}

    public static <D> void register(RecipeResourceType<D> type, Factory factory) {
        RecipeResourceDefinitions.requireRegistered(type);
        register(type.id(), factory);
    }

    public static synchronized void register(ResourceLocation id, Factory factory) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(factory, "factory");
        if (frozen != null) {
            throw new IllegalStateException("Recipe search resource registration is closed");
        }
        if (FACTORIES.putIfAbsent(id, factory) != null) {
            throw new IllegalArgumentException("Duplicate recipe search resource: " + id);
        }
    }

    record Suite(List<RecipeSearchResource> strategies, Map<String, IntList> byRecipe, boolean externalStrategies) {}

    static synchronized Suite compile(RecipeCatalog catalog) {
        if (frozen == null) {
            frozen = FACTORIES.entrySet().stream().map(entry -> new Registration(entry.getKey(), entry.getValue())).toList();
        }
        var supported = frozen.stream().map(Registration::id).collect(Collectors.toUnmodifiableSet());
        requireSupported(catalog, supported);
        var active = new HashSet<ResourceLocation>();
        var perRecipe = new LinkedHashMap<String, Set<ResourceLocation>>();
        for (var candidate : catalog.recipes().candidates()) {
            var ids = new HashSet<ResourceLocation>(supported);
            // External strategies can inspect any recipe, including empty declarations.
            ids.removeAll(BUILT_INS);
            var definition = catalog.definition(candidate.id());
            if (definition != null) {
                for (var entry : definition.resourceData().entries()) {
                    if (used(entry) && entry.type() != RecipeResourceDefinitions.ITEM) {
                        ids.add(entry.type().id());
                    }
                }
                if (!definition.itemPayments().isEmpty()) {
                    ids.add(RecipeResourceDefinitions.ITEM.id());
                }
                for (var group : definition.ingredientArrays().inputs()) {
                    if (group.resource().equals("fluid")) {
                        ids.add(RecipeResourceDefinitions.FLUID.id());
                    } else if (group.resource().equals("chemical")) {
                        ids.add(RecipeResourceDefinitions.CHEMICAL.id());
                    }
                }
            }
            if (!catalog.fluidInputRequirements(candidate.id()).isEmpty() || !catalog.guaranteedFluidOutputs(candidate.id()).isEmpty()) {
                ids.add(RecipeResourceDefinitions.FLUID.id());
            }
            // Public necessary conditions need the same captured physical queries
            // even when the native declaration does not use that resource family.
            if (!catalog.fluidSearchBindings(candidate.id()).isEmpty() || catalog.hasConditionResource(candidate.id(), ResourceType.FLUID)) {
                ids.add(RecipeResourceDefinitions.FLUID.id());
            }
            if (!catalog.chemicalSearchBindings(candidate.id()).isEmpty() || catalog.hasConditionResource(candidate.id(), ResourceType.CHEMICAL)) {
                ids.add(RecipeResourceDefinitions.CHEMICAL.id());
            }
            if (!catalog.energySearchBindings(candidate.id()).isEmpty() || catalog.hasConditionResource(candidate.id(), ResourceType.ENERGY)) {
                ids.add(RecipeResourceDefinitions.ENERGY.id());
            }
            active.addAll(ids);
            perRecipe.put(candidate.id(), ids);
        }
        var compiled = new ArrayList<RecipeSearchResource>(frozen.size());
        var indices = new Object2IntLinkedOpenHashMap<ResourceLocation>();
        for (var registration : frozen) {
            if (active.contains(registration.id())) {
                indices.put(registration.id(), compiled.size());
                compiled.add(Objects.requireNonNull(registration.factory().compile(catalog), "compiled resource search"));
            }
        }
        var masks = new HashMap<Set<ResourceLocation>, IntList>();
        var byRecipe = new LinkedHashMap<String, IntList>();
        perRecipe.forEach((id, mask) -> byRecipe.put(id, masks.computeIfAbsent(mask, keys -> {
            var selected = new IntArrayList(keys.size());
            for (var entry : indices.object2IntEntrySet()) {
                if (keys.contains(entry.getKey())) {
                    selected.add(entry.getIntValue());
                }
            }
            return IntLists.unmodifiable(selected);
        })));

        return new Suite(List.copyOf(compiled), Map.copyOf(byRecipe), !BUILT_INS.containsAll(supported));
    }

    private static <D> boolean used(RecipeResources.Entry<D> entry) {
        return !entry.type().isEmpty(entry.data());
    }

    private static void requireSupported(RecipeCatalog catalog, Set<ResourceLocation> supported) {
        for (var candidate : catalog.recipes().candidates()) {
            var definition = catalog.definition(candidate.id());
            if (definition != null) {
                for (var entry : definition.resourceData().entries()) {
                    requireSupported(entry, supported);
                }
            }
        }
    }

    private static <D> void requireSupported(RecipeResources.Entry<D> entry, Set<ResourceLocation> supported) {
        if (!entry.type().isEmpty(entry.data()) && entry.type() != RecipeResourceDefinitions.ITEM && entry.type() != RecipeResourceDefinitions.ENERGY && !supported.contains(entry.type().id())) {
            throw new IllegalArgumentException("Resource has no installed search and output strategy: " + entry.type().id());
        }
    }
}
