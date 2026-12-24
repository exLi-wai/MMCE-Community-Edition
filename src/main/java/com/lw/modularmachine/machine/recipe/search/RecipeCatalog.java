package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ModifierSequence;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemPreparation;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredPort;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemMatcherBinding;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemRecipeIndex;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.fluids.FluidStack;

import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Immutable machine recipe catalog and resource search indexes, published by
 * identity.
 */
public final class RecipeCatalog {

    private static final int DIAGNOSTIC_PORT_SLICE = 32;
    private final ResourceLocation machineId;
    private final CompiledRecipeSet<ItemResourceKey> recipes;
    private final Map<String, List<FluidRequirement>> fluidInputs;
    private final Map<String, List<FluidRequirement>> fluidOutputs;
    private final BooleanSupplier authority;
    private final RecipeCatalog root;
    private final Map<String, MachineRecipe> definitions;
    private final List<RecipeModifier> contextRules;
    private final Map<String, RecipeSelectors> selectors;
    private final Map<String, List<List<RecipeSearchBinding.FluidGroup>>> fluidSearchBindings;
    private final Map<String, List<List<RecipeSearchBinding.ChemicalGroup>>> chemicalSearchBindings;
    private final Map<String, List<List<RecipeSearchBinding.EnergyPort>>> energySearchBindings;
    private final ItemRecipeIndex itemIndex;
    private final StartupItemIndex.Compilation startupItems;
    private final PatternOutputIndex patternOutputs;
    private final Set<String> callbackRecipes;
    private final BitSet eagerPreparation = new BitSet();
    private final Map<RequiredPort, BitSet> tankRanks = new HashMap<>();
    private final BitSet unknownPorts = new BitSet();
    private final RecipeBooleanNecessaryConditions booleanConditions;
    private final RecipeSearchResourceRegistry.Suite resourceSearches;
    private final RecipeSearchExtensionRegistry.Suite searchExtensions;
    private final Map<String, Set<RecipeResourceRequirements.RequiredPort>> extensionPortRequirements;
    private final Set<RecipeResourceRequirements.RequiredPort> requiredPorts;

    record SearchEntry(ResourceLocation id, boolean transformsInputs, CompiledRecipeSet.Entry<ItemResourceKey> inputs) {}

    private final Map<String, SearchEntry> searchEntries;

    /**
     * Both base and controller-specific catalogs index the effective definitions
     * for their candidates.
     */
    public static RecipeCatalog fromDefinitions(ResourceLocation machineId, Collection<RecipeCandidate<ItemResourceKey>> candidates, Map<String, MachineRecipe> definitions, BooleanSupplier authority, RecipeCatalog root, List<RecipeModifier> contextRules) {
        return fromDefinitions(machineId, candidates, definitions, authority, root, contextRules, null);
    }

    public static RecipeCatalog fromDefinitions(ResourceLocation machineId, Collection<RecipeCandidate<ItemResourceKey>> candidates, Map<String, MachineRecipe> definitions, BooleanSupplier authority, RecipeCatalog root, List<RecipeModifier> contextRules, HolderLookup.Provider registries) {
        return new RecipeCatalog(
                machineId,
                new CompiledRecipeSet<>(candidates),
                Map.of(),
                Map.of(),
                authority,
                root,
                definitions,
                contextRules,
                Map.of(),
                registries);
    }

    public RecipeCatalog(ResourceLocation machineId, Collection<RecipeCandidate<ItemResourceKey>> candidates) {
        this(machineId, new CompiledRecipeSet<>(candidates), Map.of(), Map.of(), () -> true);
    }

    public RecipeCatalog(ResourceLocation machineId, Collection<RecipeCandidate<ItemResourceKey>> candidates, BooleanSupplier authority) {
        this(machineId, new CompiledRecipeSet<>(candidates), Map.of(), Map.of(), authority);
    }

    public RecipeCatalog(ResourceLocation machineId, CompiledRecipeSet<ItemResourceKey> recipes, BooleanSupplier authority) {
        this(machineId, recipes, Map.of(), Map.of(), authority);
    }

    public RecipeCatalog(ResourceLocation machineId, CompiledRecipeSet<ItemResourceKey> recipes, Map<String, List<FluidStack>> fluidInputs, Map<String, List<FluidStack>> fluidOutputs, BooleanSupplier authority) {
        this(machineId, recipes, fluidInputs, fluidOutputs, authority, null, Map.of(), List.of());
    }

    public RecipeCatalog(ResourceLocation machineId, CompiledRecipeSet<ItemResourceKey> recipes, Map<String, List<FluidStack>> fluidInputs, Map<String, List<FluidStack>> fluidOutputs, BooleanSupplier authority, RecipeCatalog root, Map<String, MachineRecipe> definitions, List<RecipeModifier> contextRules) {
        this(machineId, recipes, fluidInputs, fluidOutputs, authority, root, definitions, contextRules, Map.of());
    }

    public RecipeCatalog(ResourceLocation machineId, CompiledRecipeSet<ItemResourceKey> recipes, Map<String, List<FluidStack>> fluidInputs, Map<String, List<FluidStack>> fluidOutputs, BooleanSupplier authority, RecipeCatalog root, Map<String, MachineRecipe> definitions, List<RecipeModifier> contextRules, Map<String, RecipeSelectors> selectors) {
        this(machineId, recipes, fluidInputs, fluidOutputs, authority, root, definitions, contextRules, selectors, null);
    }

    private RecipeCatalog(ResourceLocation machineId, CompiledRecipeSet<ItemResourceKey> recipes, Map<String, List<FluidStack>> fluidInputs, Map<String, List<FluidStack>> fluidOutputs, BooleanSupplier authority, RecipeCatalog root, Map<String, MachineRecipe> definitions, List<RecipeModifier> contextRules, Map<String, RecipeSelectors> selectors, HolderLookup.Provider registries) {
        this.machineId = Objects.requireNonNull(machineId, "machineId");
        this.recipes = Objects.requireNonNull(recipes, "recipes");
        var inputRows = fluidRows(fluidInputs);
        var outputRows = fluidRows(fluidOutputs);
        definitions.forEach((id, recipe) -> {
            inputRows.put(id, recipe.fluidInputRequirements());
            outputRows.put(id, recipe.guaranteedFluidOutputRequirements());
        });
        this.fluidInputs = Map.copyOf(inputRows);
        this.fluidOutputs = Map.copyOf(outputRows);
        this.authority = Objects.requireNonNull(authority, "authority");
        this.root = root == null ? this : root.root();
        this.definitions = Map.copyOf(definitions);
        this.contextRules = ModifierSequence.freeze(contextRules);
        this.selectors = Map.copyOf(selectors);
        var extensionCompilation = RecipeSearchExtensionRegistry.compile(recipes, this.definitions);
        extensionPortRequirements = extensionCompilation.providerPorts();
        booleanConditions = new RecipeBooleanNecessaryConditions(extensionCompilation.bindings());
        var necessaryBindings = compileNecessaryBindings(
                extensionCompilation,
                recipes.candidates().stream().map(RecipeCandidate::id).toList());
        fluidSearchBindings = necessaryBindings.fluidBindings();
        chemicalSearchBindings = necessaryBindings.chemicalBindings();
        energySearchBindings = necessaryBindings.energyBindings();
        itemIndex = ItemRecipeIndex
                .withBoundClauses(recipes, necessaryBindings.itemBindings(), conditionLeaves(ResourceType.ITEM));
        var ports = new HashSet<RecipeResourceRequirements.RequiredPort>();
        var planningEntries = new HashMap<String, SearchEntry>();
        searchExtensions = extensionCompilation.bindIndex(itemIndex);
        var transformedRanks = searchExtensions.transformedRanks();
        for (int rank = 0; rank < recipes.candidates().size(); rank++) {
            var entry = recipes.entries().get(rank);
            var definition = this.definitions.get(entry.recipe.id());
            indexTanks(rank, definition);
            for (var port : extensionPortRequirements.getOrDefault(entry.recipe.id(), Set.of())) {
                indexTank(rank, port);
            }
            if (definition != null) {
                ports.addAll(definition.requiredPorts());
            }
            var candidate = RecipeItemPreparation.inputCandidate(entry.recipe, definition);
            boolean transforms = transformedRanks.get(rank);
            planningEntries.put(
                    candidate.id(),
                    new SearchEntry(
                            definition == null ? null : ResourceLocation.parse(candidate.id()),
                            transforms,
                            candidate == entry.recipe ? entry : CompiledRecipeSet.compileCandidate(candidate)));
        }
        searchEntries = Map.copyOf(planningEntries);
        extensionPortRequirements.values().forEach(ports::addAll);
        requiredPorts = Set.copyOf(ports);
        resourceSearches = RecipeSearchResourceRegistry.compile(this);
        patternOutputs = registries == null || hasExternalSearchStrategies() ? null : new PatternOutputIndex(recipes, this.definitions, registries);
        startupItems = hasExternalSearchStrategies() ? null : StartupItemIndex
                .compile(recipes, this.definitions, itemIndex);
        var callbacks = new HashSet<String>();
        for (var entry : recipes.entries()) {
            var definition = this.definitions.get(entry.recipe.id());
            boolean callback = definition == null || StartupItemIndex.hasItemCallbacks(definition);
            if (callback) {
                callbacks.add(entry.recipe.id());
            }
            if (callback || !resourceSearches.byRecipe().get(entry.recipe.id()).isEmpty() || !definition.ingredientArrays().randomOutputs().isEmpty() || definition.ingredientArrays().inputs().stream().anyMatch(group -> group.optional())) {
                eagerPreparation.set(entry.rank);
            }
        }
        callbackRecipes = Set.copyOf(callbacks);
    }

    private RecipeCatalog(RecipeCatalog prepared, BooleanSupplier authority) {
        machineId = prepared.machineId;
        recipes = prepared.recipes;
        fluidInputs = prepared.fluidInputs;
        fluidOutputs = prepared.fluidOutputs;
        this.authority = Objects.requireNonNull(authority, "authority");
        root = this;
        definitions = prepared.definitions;
        contextRules = prepared.contextRules;
        selectors = prepared.selectors;
        fluidSearchBindings = prepared.fluidSearchBindings;
        chemicalSearchBindings = prepared.chemicalSearchBindings;
        energySearchBindings = prepared.energySearchBindings;
        itemIndex = prepared.itemIndex;
        startupItems = prepared.startupItems;
        patternOutputs = prepared.patternOutputs;
        callbackRecipes = prepared.callbackRecipes;
        eagerPreparation.or(prepared.eagerPreparation);
        tankRanks.putAll(prepared.tankRanks);
        unknownPorts.or(prepared.unknownPorts);
        booleanConditions = prepared.booleanConditions;
        resourceSearches = prepared.resourceSearches;
        searchExtensions = prepared.searchExtensions;
        extensionPortRequirements = prepared.extensionPortRequirements;
        searchEntries = prepared.searchEntries;
        requiredPorts = prepared.requiredPorts;
    }

    private static Map<String, List<FluidRequirement>> fluidRows(Map<String, List<FluidStack>> stacks) {
        var result = new HashMap<String, List<FluidRequirement>>();
        stacks.forEach(
                (id, values) -> result.put(
                        id,
                        values.stream().filter(stack -> !stack.isEmpty()).map(stack -> new FluidRequirement(stack, 1)).toList()));
        return result;
    }

    private static <C extends RecipeSearchCondition, T> List<List<T>> projectedGroups(List<RecipeSearchBinding> bindings, ResourceType resource, Class<C> type, Function<C, T> value) {
        return RecipeSearchConditionCompiler.projectAll(bindings, resource).stream()
                .map(clause -> clause.stream().map(type::cast).map(value).toList()).toList();
    }

    static NecessaryBindings compileNecessaryBindings(RecipeSearchExtensionRegistry.Compilation extensions, List<String> recipeIds) {
        if (extensions.bindings().size() != recipeIds.size()) {
            throw new IllegalArgumentException("Search extension bindings must match the recipe rank space");
        }
        var itemBindings = new ArrayList<List<List<RecipeSearchBinding.ItemGroup>>>(recipeIds.size());
        var fluids = new HashMap<String, List<List<RecipeSearchBinding.FluidGroup>>>();
        var chemicals = new HashMap<String, List<List<RecipeSearchBinding.ChemicalGroup>>>();
        var energies = new HashMap<String, List<List<RecipeSearchBinding.EnergyPort>>>();
        for (int rank = 0; rank < recipeIds.size(); rank++) {
            var bindings = extensions.bindings().get(rank);
            itemBindings.add(
                    projectedGroups(
                            bindings,
                            ResourceType.ITEM,
                            RecipeSearchCondition.Item.class,
                            RecipeSearchCondition.Item::requirement));
            var recipeId = recipeIds.get(rank);
            fluids.put(
                    recipeId,
                    projectedGroups(
                            bindings,
                            ResourceType.FLUID,
                            RecipeSearchCondition.Fluid.class,
                            RecipeSearchCondition.Fluid::requirement));
            chemicals.put(
                    recipeId,
                    projectedGroups(
                            bindings,
                            ResourceType.CHEMICAL,
                            RecipeSearchCondition.Chemical.class,
                            RecipeSearchCondition.Chemical::requirement));
            energies.put(
                    recipeId,
                    projectedGroups(
                            bindings,
                            ResourceType.ENERGY,
                            RecipeSearchCondition.EnergyPort.class,
                            RecipeSearchCondition.EnergyPort::requirement));
        }
        return new NecessaryBindings(itemBindings, fluids, chemicals, energies);
    }

    record NecessaryBindings(
                             List<List<List<RecipeSearchBinding.ItemGroup>>> itemBindings,
                             Map<String, List<List<RecipeSearchBinding.FluidGroup>>> fluidBindings,
                             Map<String, List<List<RecipeSearchBinding.ChemicalGroup>>> chemicalBindings,
                             Map<String, List<List<RecipeSearchBinding.EnergyPort>>> energyBindings) {

        NecessaryBindings {
            itemBindings = List.copyOf(itemBindings);
            fluidBindings = Map.copyOf(fluidBindings);
            chemicalBindings = Map.copyOf(chemicalBindings);
            energyBindings = Map.copyOf(energyBindings);
        }
    }

    /** Fresh publication identity over immutable, already compiled base data. */
    public RecipeCatalog publish(BooleanSupplier authority) {
        if (root != this || !contextRules.isEmpty()) {
            throw new IllegalStateException("Only a base recipe catalog can be published");
        }
        return new RecipeCatalog(this, authority);
    }

    boolean hasDynamicInputRecipes() {
        return searchExtensions.hasTransformedInputs();
    }

    private void indexTank(int rank, RequiredPort port) {
        if (port.kind().resource() == ResourceType.FLUID || port.kind().resource() == ResourceType.CHEMICAL) {
            tankRanks.computeIfAbsent(port, ignored -> new BitSet()).set(rank);
        }
    }

    private void indexTanks(int rank, MachineRecipe definition) {
        if (definition == null) {
            unknownPorts.set(rank);
            return;
        }
        for (var port : definition.requiredPorts()) {
            indexTank(rank, port);
        }
        // Optional catalysts can change the prepared recipe without requiring a port.
        for (var group : definition.ingredientArrays().inputs()) {
            if (group.optional() && ("fluid".equals(group.resource()) || "chemical".equals(group.resource()))) {
                var kind = "fluid".equals(group.resource()) ? PortKind.FLUID_INPUT : PortKind.CHEMICAL_INPUT;
                tankRanks.computeIfAbsent(new RequiredPort(kind, group.selector()), ignored -> new BitSet()).set(rank);
            }
        }
    }

    boolean usesTank(BitSet candidates, PortKind kind, String selector) {
        var ranks = tankRanks.get(new RequiredPort(kind, selector));
        return unknownPorts.intersects(candidates) || ranks != null && ranks.intersects(candidates);
    }

    int firstFluidInput(BitSet candidates, String selector) {
        var ranks = tankRanks.get(new RequiredPort(PortKind.FLUID_INPUT, selector));
        if (ranks == null && unknownPorts.isEmpty()) {
            return Integer.MAX_VALUE;
        }
        var eligible = (BitSet) unknownPorts.clone();
        if (ranks != null) {
            eligible.or(ranks);
        }
        if (candidates != null) {
            eligible.and(candidates);
        }
        int first = eligible.nextSetBit(0);
        return first < 0 ? Integer.MAX_VALUE : first;
    }

    StartupItemIndex startupItems() {
        return startupItems == null || RecipePreparationHandlers.hasPreChecks(machineId) ? null : startupItems.index();
    }

    String startupFallback() {
        return startupItems == null ? "EXTERNAL_STRATEGY" : startupItems.fallback();
    }

    PatternOutputIndex patternOutputs() {
        return RecipePreparationHandlers.hasPreChecks(machineId) ? null : patternOutputs;
    }

    boolean canDeferPreparation(String id) {
        return !eagerPreparation.get(recipes.rankOf(id));
    }

    boolean supportsLockedRestart() {
        return !hasExternalSearchStrategies();
    }

    /** Unknown strategies and callbacks retain the full controller data fence. */
    public boolean requiresScriptData(Set<String> allowedIds) {
        return hasExternalSearchStrategies() || allowedIds != null && allowedIds.size() == 1 && recipes.rankOf(allowedIds.iterator().next()) < 0 || hasAllowedCallback(allowedIds, RecipePreparationHandlers.startCheckRecipes(machineId)) || hasAllowedCallback(allowedIds, callbackRecipes);
    }

    private static boolean hasAllowedCallback(Set<String> allowedIds, Set<String> callbacks) {
        if (allowedIds == null || callbacks.isEmpty()) {
            return !callbacks.isEmpty();
        }
        // Use the final lock/allowlist intersection. Probe only the smaller set.
        var smaller = callbacks.size() <= allowedIds.size() ? callbacks : allowedIds;
        var larger = smaller == callbacks ? allowedIds : callbacks;
        for (String id : smaller) {
            if (larger.contains(id)) {
                return true;
            }
        }
        return false;
    }

    boolean hasExternalSearchStrategies() {
        return resourceSearches.externalStrategies() || searchExtensions.external();
    }

    boolean hasProviderConditions(String recipeId) {
        return extensionPortRequirements.containsKey(recipeId);
    }

    boolean allDiagnosticRolesPresent(RecipeResourceRequirements roles, CandidateFilter filter) {
        if (filter.allowedIds != null && filter.allowedIds.size() == 1) {
            var recipeId = filter.allowedIds.iterator().next();
            var required = new HashSet<>(extensionPortRequirements.getOrDefault(recipeId, Set.of()));
            var definition = definitions.get(recipeId);
            if (definition != null) {
                required.addAll(definition.requiredPorts());
            }
            return required.size() <= DIAGNOSTIC_PORT_SLICE && roles.containsAll(required);
        }
        // Large selector sets keep the normal resumable diagnostic pass.
        return requiredPorts.size() <= DIAGNOSTIC_PORT_SLICE && roles.containsAll(requiredPorts);
    }

    /**
     * Shared by every group in one search. Only the compiled necessary-condition
     * queries may exclude a candidate; unknown extensions contribute no condition.
     */
    static final class CandidateFilter {

        final Set<String> allowedIds;
        final int firstRank;
        final BitSet allowedRanks;
        private final BitSet transformedRanks;

        CandidateFilter(CompiledRecipeSet<?> recipes, RecipeSearchExtensionRegistry.Suite extensions, Set<String> allowed) {
            allowedIds = allowed == null ? null : Set.copyOf(allowed);
            var transformed = extensions.transformedRanks();
            if (allowedIds == null) {
                allowedRanks = null;
                firstRank = 0;
                transformedRanks = transformed;
            } else {
                allowedRanks = new BitSet();
                int first = recipes.size();
                transformedRanks = new BitSet();
                for (var id : allowedIds) {
                    int rank = recipes.rankOf(id);
                    if (rank >= 0) {
                        allowedRanks.set(rank);
                        first = Math.min(first, rank);
                        if (transformed.get(rank)) {
                            transformedRanks.set(rank);
                        }
                    }
                }
                firstRank = first;
            }
        }
    }

    CandidateFilter candidateFilter(Set<String> allowed) {
        return new CandidateFilter(recipes, searchExtensions, allowed);
    }

    Set<ItemResourceKey> itemInputAliases() {
        return itemIndex.aliases();
    }

    Set<ItemResourceKey> itemInputMatchers() {
        return itemIndex.matchers();
    }

    List<ItemMatcherBinding> itemInputMatchers(Item item) {
        return itemIndex.matchers(item);
    }

    ItemMatcherBinding exactItemInputMatcher(ItemResourceKey physical) {
        return itemIndex.exactMatcher(physical);
    }

    SearchEntry searchEntry(String id) {
        return searchEntries.get(id);
    }

    final class CapturedResources {

        private static final int MAX_PHYSICAL_DIAGNOSTIC_QUERIES = 32;
        private final List<RecipeSearchResource.Captured> all = new ArrayList<>();
        private final Map<IntList, List<RecipeSearchResource.Captured>> subsets = new HashMap<>();
        private final IntList selectedStrategies;
        private final List<ResourceInputQuery> independentPhysicalInputs = new ArrayList<>();
        private boolean physicalDiagnosticsComplete = true;
        private boolean otherInputAnchors;

        CapturedResources(String lockedRecipe) {
            selectedStrategies = lockedRecipe == null ? null : resourceSearches.byRecipe().get(lockedRecipe);
        }

        boolean complete() {
            return all
                    .size() == (selectedStrategies == null ? resourceSearches.strategies().size() : selectedStrategies.size());
        }

        void captureNext(RecipeExecutionTicket ticket, RecipeSearchResources resources) {
            int index = selectedStrategies == null ? all.size() : selectedStrategies.getInt(all.size());
            var strategy = resourceSearches.strategies().get(index);
            var captured = strategy.capture(ticket, resources);
            all.add(captured);
            if (captured.independentPhysicalInputQuery()) {
                if (independentPhysicalInputs.size() < MAX_PHYSICAL_DIAGNOSTIC_QUERIES) {
                    independentPhysicalInputs.add(captured.inputs());
                } else {
                    physicalDiagnosticsComplete = false;
                }
            } else if (!hasExternalSearchStrategies()) {
                otherInputAnchors |= captured.inputs().hasAnchors();
            }
        }

        List<RecipeSearchResource.Captured> all() {
            return all;
        }

        boolean missingPhysicalInputs(Map<ItemResourceKey, Long> items, CandidateFilter filter) {
            if (!filter.transformedRanks.isEmpty() || hasExternalSearchStrategies() || !physicalDiagnosticsComplete || filter.firstRank >= recipes.size()) {
                return false;
            }
            int singleRank = recipes.size() == 1 || filter.allowedIds != null && filter.allowedIds.size() == 1 ? filter.firstRank : -1;
            return physicalInputsExcluded(
                    RequiredInputQuery.fromImmutableSnapshot(itemIndex.inputs(), items),
                    independentPhysicalInputs,
                    otherInputAnchors,
                    singleRank);
        }

        List<RecipeSearchResource.Captured> forRecipe(String id) {
            if (selectedStrategies != null) {
                return all;
            }
            var indices = resourceSearches.byRecipe().getOrDefault(id, IntLists.emptyList());
            return indices.size() == all.size() ? all : subsets
                    .computeIfAbsent(indices, selected -> selected.intStream().mapToObj(all::get).toList());
        }
    }

    /**
     * Called only after the complete, unpruned static candidate intersection was
     * empty.
     */
    static boolean physicalInputsExcluded(ResourceInputQuery items, List<ResourceInputQuery> independentPhysicalInputs, boolean otherInputAnchors, int singleRank) {
        boolean hasAnchors = items.hasAnchors() || independentPhysicalInputs.stream().anyMatch(ResourceInputQuery::hasAnchors);
        if (!hasAnchors) {
            return false;
        }
        if (!otherInputAnchors) {
            return true;
        }
        // With competing indexes an empty intersection has ambiguous provenance. A
        // locked rank costs at most one check per bounded diagnostic query. Broader
        // filters keep normal retries.
        if (singleRank < 0) {
            return false;
        }
        if (items.hasAnchors() && !items.matchesRank(singleRank)) {
            return true;
        }
        return independentPhysicalInputs.stream().filter(ResourceInputQuery::hasAnchors)
                .anyMatch(query -> !query.matchesRank(singleRank));
    }

    List<RecipeSearchResource.Captured> captureForRecipe(String id, RecipeExecutionTicket ticket, RecipeSearchResources resources) {
        return resourceSearches.byRecipe().getOrDefault(id, IntLists.emptyList()).intStream()
                .mapToObj(index -> resourceSearches.strategies().get(index).capture(ticket, resources)).toList();
    }

    RecipeExecutionTicket ticketForRecipe(RecipeExecutionTicket ticket, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition) {
        // An extension may inspect any physical port, including undeclared roles.
        return hasExternalSearchStrategies() ? ticket : ticket.forRecipePorts(
                RecipeResourceRequirements.forCandidate(
                        this,
                        candidate,
                        definition,
                        extensionPortRequirements.getOrDefault(candidate.id(), Set.of())),
                definition == null || RecipeItemPreparation.transformsOutputs(definition) || definition.outputs().stream().anyMatch(output -> output.chance() != 1.0D) || definition.triggeredResources().rows().stream()
                        .anyMatch(row -> row.resource().equals("item")) ? null : candidate.outputs().stream()
                                .map(RecipeCandidate.Output::key).collect(Collectors.toUnmodifiableSet()));
    }

    CandidateQuery candidateQuery(Map<ItemResourceKey, Long> items, List<RecipeSearchResource.Captured> resources, CandidateFilter filter, int rankLimit, BitSet rejected) {
        return candidateQuery(items, resources, filter, rankLimit, rejected, null);
    }

    CandidateQuery candidateQuery(Map<ItemResourceKey, Long> items, List<RecipeSearchResource.Captured> resources, CandidateFilter filter, int rankLimit, BitSet rejected, BitSet seedRanks) {
        var queries = new ArrayList<ResourceInputQuery>(resources.size() + 1);
        queries.add(itemIndex.query(items));
        for (var resource : resources) {
            queries.add(resource.inputs());
        }
        if (booleanConditions.active()) {
            queries.add(booleanConditions.bind(queries));
        }
        return new CandidateQuery(recipes, queries, filter, rankLimit, rejected, seedRanks);
    }

    /** Internal cross-package access for recipe orchestration. */
    public List<RecipeSearchCondition> conditionLeaves(ResourceType resource) {
        return booleanConditions.leaves(resource);
    }

    BitSet itemCandidatesAffectedBy(Set<ItemResourceKey> newlyAvailableKeys) {
        var affected = itemIndex.potentiallyAffectedRanks(newlyAvailableKeys);
        affected.or(itemIndex.fallbackRanks());
        return affected;
    }

    BitSet booleanItemConditionRanks() {
        return booleanConditions.ranksUsing(ResourceType.ITEM);
    }

    boolean hasConditionResource(String recipeId, ResourceType resource) {
        int rank = recipes.rankOf(recipeId);
        return rank >= 0 && booleanConditions.uses(rank, resource);
    }

    /**
     * Budgeted rank query. Necessary conditions only exclude a rank; preparation
     * remains authoritative. Candidate materialization uses this query's owner
     * budget as well.
     */
    static final class CandidateQuery {

        private final CompiledRecipeSet<ItemResourceKey> recipes;
        private final List<ResourceInputQuery> queries;
        private final Set<String> allowedIds;
        private final int rankLimit;
        private final BitSet rejected;
        private final BitSet selected = new BitSet();
        private final BitSet itemSelected = new BitSet();
        private final BitSet seedRanks;
        private final List<RecipeCandidate<ItemResourceKey>> materialized = new ArrayList<>();
        private final List<RecipeCandidate<ItemResourceKey>> materializedView = Collections.unmodifiableList(materialized);
        private int rank;
        private int sourceQueryIndex;
        private ResourceInputQuery.CandidateRanks sourceRanks;
        private int queryIndex;
        private int selectedCursor;
        private ResourceInputQuery.RankMatcher matcher;
        private boolean rejectedCurrent;
        private boolean rankStarted;
        private boolean sourceSelectionComplete;
        private boolean sourceRankInitialized;
        private boolean screeningComplete;
        private boolean complete;

        CandidateQuery(CompiledRecipeSet<ItemResourceKey> recipes, List<ResourceInputQuery> queries, CandidateFilter filter, int rankLimit, BitSet rejected) {
            this(recipes, queries, filter, rankLimit, rejected, null);
        }

        CandidateQuery(CompiledRecipeSet<ItemResourceKey> recipes, List<ResourceInputQuery> queries, CandidateFilter filter, int rankLimit, BitSet rejected, BitSet seedRanks) {
            this.recipes = Objects.requireNonNull(recipes, "recipes");
            this.queries = List.copyOf(queries);
            allowedIds = Objects.requireNonNull(filter, "filter").allowedIds;
            this.rankLimit = Math.min(Math.max(0, rankLimit), recipes.size());
            this.rejected = rejected == null ? new BitSet() : (BitSet) rejected.clone();
            this.seedRanks = seedRanks == null ? null : (BitSet) seedRanks.clone();
            if (this.rankLimit == 0) {
                complete = true;
            } else if (this.seedRanks != null) {
                if (filter.allowedRanks != null) {
                    this.seedRanks.and(filter.allowedRanks);
                }
                this.seedRanks.clear(this.rankLimit, Math.max(this.rankLimit, this.seedRanks.length()));
                sourceSelectionComplete = true;
                sourceRankInitialized = true;
                rank = this.seedRanks.nextSetBit(0);
            }
        }

        int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative candidate-query budget");
            }
            if (complete || budget == 0) {
                return 0;
            }
            int used = 0;
            while (!sourceSelectionComplete && used < budget) {
                if (sourceQueryIndex == queries.size()) {
                    sourceSelectionComplete = true;
                    rank = 0;
                    break;
                }
                var candidateRanks = queries.get(sourceQueryIndex++).candidateRanks(allowedIds, rankLimit);
                used++;
                if (candidateRanks != null) {
                    sourceRanks = candidateRanks;
                    sourceSelectionComplete = true;
                }
            }
            if (!sourceSelectionComplete) {
                return used;
            }
            if (sourceRanks != null && !sourceRanks.complete()) {
                used += sourceRanks.advance(budget - used);
                if (!sourceRanks.complete()) {
                    return used;
                }
            }
            if (sourceRanks != null && sourceRanks.complete() && !sourceRankInitialized) {
                rank = sourceRanks.nextRank();
                sourceRankInitialized = true;
            }
            while (!screeningComplete && used < budget) {
                if (rank < 0 || rank >= rankLimit) {
                    beginMaterialization();
                    break;
                }
                if (sourceRanks == null && !rankStarted) {
                    rankStarted = true;
                    used++;
                    if (used >= budget) {
                        break;
                    }
                }
                String id = recipes.candidates().get(rank).id();
                if (allowedIds != null && !allowedIds.contains(id)) {
                    nextRank();
                    rankStarted = false;
                    continue;
                }
                if (rejected.get(rank)) {
                    nextRank();
                    queryIndex = 0;
                    matcher = null;
                    rankStarted = false;
                    continue;
                }
                if (queryIndex == queries.size()) {
                    selected.set(rank);
                    nextRank();
                    queryIndex = 0;
                    matcher = null;
                    rankStarted = false;
                    continue;
                }
                var query = queries.get(queryIndex);
                if (!query.hasAnchors()) {
                    if (queryIndex == 0) {
                        itemSelected.set(rank);
                    }
                    queryIndex++;
                    used++;
                    continue;
                }
                if (matcher == null) {
                    matcher = query.matcher(rank);
                }
                int charge = matcher.advance(budget - used);
                used += charge;
                if (!matcher.complete()) {
                    break;
                }
                if (!matcher.matches()) {
                    rejectedCurrent = true;
                } else if (queryIndex == 0) {
                    itemSelected.set(rank);
                }
                matcher = null;
                queryIndex++;
                if (rejectedCurrent) {
                    nextRank();
                    queryIndex = 0;
                    rejectedCurrent = false;
                    rankStarted = false;
                }
            }
            if (!screeningComplete && (rank < 0 || rank >= rankLimit)) {
                beginMaterialization();
            }
            while (screeningComplete && !complete && used < budget) {
                int next = selectedCursor;
                if (next < 0) {
                    complete = true;
                    break;
                }
                selectedCursor = selected.nextSetBit(next + 1);
                used++;
                if (!rejected.get(next)) {
                    materialized.add(recipes.candidates().get(next));
                }
            }
            return used;
        }

        private void beginMaterialization() {
            screeningComplete = true;
            selectedCursor = selected.nextSetBit(0);
        }

        private void nextRank() {
            if (seedRanks != null) {
                rank = seedRanks.nextSetBit(rank + 1);
            } else if (sourceRanks != null) {
                rank = sourceRanks.nextRank();
            } else {
                rank++;
            }
        }

        boolean complete() {
            return complete;
        }

        List<RecipeCandidate<ItemResourceKey>> candidates() {
            if (!complete) {
                throw new IllegalStateException("Candidate query is still pending");
            }
            return materializedView;
        }

        BitSet itemCandidateRanks() {
            if (!complete) {
                throw new IllegalStateException("Candidate query is still pending");
            }
            return (BitSet) itemSelected.clone();
        }
    }

    public RecipeSelectors selectors(String recipeId) {
        var recipe = definitions.get(recipeId);
        return recipe == null ? selectors.getOrDefault(recipeId, RecipeSelectors.NONE) : recipe.selectors();
    }

    public RecipeCatalog root() {
        return root;
    }

    public MachineRecipe definition(String id) {
        return definitions.get(id);
    }

    public List<RecipeModifier> contextRules() {
        return contextRules;
    }

    public ResourceLocation machineId() {
        return machineId;
    }

    public CompiledRecipeSet<ItemResourceKey> recipes() {
        return recipes;
    }

    public List<FluidStack> fluidInputs(String recipeId) {
        return fluidInputRequirements(recipeId).stream().map(FluidRequirement::stack).toList();
    }

    public List<FluidStack> fluidOutputs(String recipeId) {
        return guaranteedFluidOutputs(recipeId).stream().map(FluidRequirement::stack).toList();
    }

    /** Internal cross-package access for recipe orchestration. */
    public List<FluidRequirement> fluidInputRequirements(String recipeId) {
        return fluidInputs.getOrDefault(recipeId, List.of());
    }

    /** Internal cross-package access for recipe orchestration. */
    public List<List<RecipeSearchBinding.FluidGroup>> fluidSearchBindings(String recipeId) {
        return fluidSearchBindings.getOrDefault(recipeId, List.of());
    }

    /** Internal cross-package access for recipe orchestration. */
    public List<List<RecipeSearchBinding.ChemicalGroup>> chemicalSearchBindings(String recipeId) {
        return chemicalSearchBindings.getOrDefault(recipeId, List.of());
    }

    /** Internal cross-package access for recipe orchestration. */
    public List<List<RecipeSearchBinding.EnergyPort>> energySearchBindings(String recipeId) {
        return energySearchBindings.getOrDefault(recipeId, List.of());
    }

    /** Internal cross-package access for recipe orchestration. */
    public List<FluidRequirement> guaranteedFluidOutputs(String recipeId) {
        return fluidOutputs.getOrDefault(recipeId, List.of());
    }

    public boolean isCurrent() {
        return authority.getAsBoolean();
    }
}
