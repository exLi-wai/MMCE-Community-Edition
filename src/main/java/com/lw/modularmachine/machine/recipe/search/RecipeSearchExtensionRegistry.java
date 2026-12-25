package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBindingProvider;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionContract;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionId;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemRecipeIndex;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.ObjLongConsumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Frozen, catalog-scoped recipe-search extension registry.
 *
 * <p>
 * Registration is a startup/reload operation. Compiled extension instances are
 * immutable and contain no world, block entity, inventory or ticket state;
 * those values are captured later by the ordinary search owner.
 * </p>
 */
public final class RecipeSearchExtensionRegistry {

    private static final ResourceLocation INGREDIENT_INPUTS = ResourceLocation
            .fromNamespaceAndPath("mmcece", "ingredient_inputs");
    private static final RecipeSearchExtensionContract INGREDIENT_INPUTS_CONTRACT = new RecipeSearchExtensionContract(
            RecipeSearchExtensionContract.MatcherSemantics.AND,
            RecipeSearchExtensionContract.Proof.SOUND,
            Set.of(ResourceType.ITEM, ResourceType.FLUID, ResourceType.CHEMICAL, ResourceType.ENERGY),
            List.of(
                    new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                    new RecipeSearchExtensionContract.ResourcePresence(ResourceType.FLUID),
                    new RecipeSearchExtensionContract.ResourcePresence(ResourceType.CHEMICAL),
                    new RecipeSearchExtensionContract.ItemMatcherLanguage(
                            Set.of(
                                    RecipeSearchExtensionContract.MatcherKind.EXACT,
                                    RecipeSearchExtensionContract.MatcherKind.ITEM,
                                    RecipeSearchExtensionContract.MatcherKind.TAG,
                                    RecipeSearchExtensionContract.MatcherKind.ANY_OF)),
                    new RecipeSearchExtensionContract.FluidIdentityLanguage(),
                    new RecipeSearchExtensionContract.ChemicalIdentityLanguage(),
                    new RecipeSearchExtensionContract.EnergyHatchLanguage()));
    private static final RegistrationBook REGISTRATIONS = new RegistrationBook();

    private enum Builtin {
        ITEM_INPUTS
    }

    static {
        register(
                new RecipeSearchExtensionId<>(
                        INGREDIENT_INPUTS,
                        Codec.unit(Builtin.ITEM_INPUTS),
                        Set.of(ResourceType.ITEM, ResourceType.FLUID, ResourceType.CHEMICAL, ResourceType.ENERGY),
                        INGREDIENT_INPUTS_CONTRACT),
                Builtin.ITEM_INPUTS,
                (type, declaration, recipes, definitions) -> new IngredientInputsExtension());
    }

    private RecipeSearchExtensionRegistry() {}

    /**
     * Conditional catalyst rules can change every row in their declared target and
     * IO. Internal cross-package access for recipe orchestration.
     */
    public static boolean hasConditionalRule(MachineRecipe definition, RecipeModifier.Target target, RecipeModifier.Io io) {
        if (definition == null) {
            return false;
        }
        return definition.ingredientArrays().inputs().stream().flatMap(group -> group.recipeModifiers().stream()).anyMatch(
                rule -> rule.target() == target && rule.io() == io || target == RecipeModifier.Target.ENERGY && io == RecipeModifier.Io.INPUT && rule.target() == RecipeModifier.Target.DURATION);
    }

    @FunctionalInterface
    public interface Factory<D> {

        /**
         * Compile catalog-only state. The recipe set is already in stable priority and
         * ID order; definitions are immutable. Implementations must not capture live
         * world, block entity, inventory or ticket state.
         */
        RecipeSearchExtension compile(RecipeSearchExtensionId<D> type, D declaration, CompiledRecipeSet<ItemResourceKey> recipes, Map<String, MachineRecipe> definitions);
    }

    record Registration<D>(RecipeSearchExtensionId<D> type, Tag declaration, Factory<D> factory) {

        RecipeSearchExtension compile(CompiledRecipeSet<ItemResourceKey> recipes, Map<String, MachineRecipe> definitions) {
            D decoded = type.codec().parse(NbtOps.INSTANCE, declaration.copy()).getOrThrow();
            return factory.compile(type, decoded, recipes, definitions);
        }
    }

    private record Compiled(RecipeSearchExtension extension) {

        private Compiled {
            Objects.requireNonNull(extension, "extension");
        }
    }

    /**
     * Register before the first recipe catalog is compiled. Duplicate IDs and
     * registration after the registry freezes are rejected.
     */
    public static synchronized <D> void register(RecipeSearchExtensionId<D> type, D declaration, Factory<D> factory) {
        REGISTRATIONS.register(type, declaration, factory);
    }

    static <D> void registerPublic(RecipeSearchExtensionId<D> type, D declaration, RecipeSearchBindingProvider<D> provider) {
        register(type, declaration, publicFactory(provider));
    }

    static <D> Factory<D> publicFactory(RecipeSearchBindingProvider<D> provider) {
        Objects.requireNonNull(provider, "provider");
        return (registeredType, decoded, recipes, definitions) -> {
            var bindings = new LinkedHashMap<String, RecipeSearchBinding>();
            for (var candidate : recipes.candidates()) {
                var binding = Objects.requireNonNull(
                        provider.bind(ResourceLocation.parse(candidate.id()), decoded),
                        "Recipe-search binding provider returned null");
                binding.ifPresent(value -> bindings.put(candidate.id(), value));
            }
            return new PublicRecipeSearchExtension<>(registeredType, bindings);
        };
    }

    static synchronized Compilation compile(CompiledRecipeSet<ItemResourceKey> recipes, Map<String, MachineRecipe> definitions) {
        var frozen = REGISTRATIONS.freeze();
        var extensions = new ArrayList<RecipeSearchExtension>(frozen.size());
        var bindings = new ArrayList<List<RecipeSearchBinding>>(recipes.size());
        for (int rank = 0; rank < recipes.size(); rank++) {
            bindings.add(new ArrayList<>());
        }
        var transformed = new BitSet(recipes.size());
        var fallback = new BitSet(recipes.size());
        var providerHatches = new HashMap<String, Set<RecipeResourceRequirements.RequiredHatch>>();
        boolean external = false;
        for (var registration : frozen) {
            var extension = Objects.requireNonNull(
                    registration.compile(recipes, definitions),
                    () -> "Compiled search extension is null: " + registration.type().id());
            if (!registration.type().id().equals(extension.id())) {
                throw new IllegalArgumentException(
                        "Search extension factory changed id: " + registration.type().id() + " -> " + extension.id());
            }
            if (!registration.type().resources().equals(extension.resources())) {
                throw new IllegalArgumentException(
                        "Search extension resource declaration changed: " + registration.type().id());
            }
            if (!registration.type().contract().equals(extension.contract())) {
                throw new IllegalArgumentException("Search extension contract changed: " + registration.type().id());
            }
            extensions.add(extension);
            external |= extension.external();
            for (int rank = 0; rank < recipes.candidates().size(); rank++) {
                var candidate = recipes.candidates().get(rank);
                var definition = definitions.get(candidate.id());
                boolean applies = extension.applies(candidate.id(), definition);
                if (applies) {
                    if (extension.transformsInputs(candidate.id(), definition)) {
                        transformed.set(rank);
                    }
                }
                var binding = applies ? extension.bind(candidate.id(), candidate, definition) : null;
                boolean hasSoundBinding = binding != null && extension.contract().canExclude(binding, extension.indexable(candidate.id(), definition));
                if (applies && hasSoundBinding) {
                    bindings.get(rank).add(binding);
                    if (extension instanceof PublicRecipeSearchExtension<?>) {
                        providerHatches.computeIfAbsent(candidate.id(), ignored -> new HashSet<>()).addAll(requiredHatches(binding));
                    }
                } else if (applies) {
                    fallback.set(rank);
                }
            }
        }
        return new Compilation(
                List.copyOf(extensions),
                bindings.stream().map(List::copyOf).toList(),
                transformed,
                fallback,
                freezeProviderHatches(providerHatches),
                external);
    }

    private static Set<RecipeResourceRequirements.RequiredHatch> requiredHatches(RecipeSearchBinding binding) {
        var hatches = new HashSet<RecipeResourceRequirements.RequiredHatch>();
        binding.requiredItems().forEach(
                group -> hatches.add(new RecipeResourceRequirements.RequiredHatch(HatchKind.ITEM_INPUT, group.selector())));
        binding.requiredFluids().forEach(
                group -> hatches.add(new RecipeResourceRequirements.RequiredHatch(HatchKind.FLUID_INPUT, group.selector())));
        binding.requiredChemicals().forEach(
                group -> hatches.add(new RecipeResourceRequirements.RequiredHatch(HatchKind.CHEMICAL_INPUT, group.selector())));
        binding.requiredEnergyHatches().forEach(
                hatch -> hatches.add(
                        new RecipeResourceRequirements.RequiredHatch(
                                hatch.io() == RecipeModifier.Io.INPUT ? HatchKind.ENERGY_INPUT : HatchKind.ENERGY_OUTPUT,
                                hatch.selector())));
        return Set.copyOf(hatches);
    }

    private static Map<String, Set<RecipeResourceRequirements.RequiredHatch>> freezeProviderHatches(Map<String, Set<RecipeResourceRequirements.RequiredHatch>> providerHatches) {
        var frozen = new HashMap<String, Set<RecipeResourceRequirements.RequiredHatch>>();
        providerHatches.forEach((recipeId, hatches) -> frozen.put(recipeId, Set.copyOf(hatches)));
        return Map.copyOf(frozen);
    }

    static final class RegistrationBook {

        private final Map<ResourceLocation, Registration<?>> registrations = new LinkedHashMap<>();
        private List<Registration<?>> frozen;

        synchronized <D> void register(RecipeSearchExtensionId<D> type, D declaration, Factory<D> factory) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(factory, "factory");
            if (frozen != null) {
                throw new IllegalStateException("Recipe search extension registration is closed");
            }
            var encoded = type.codec().encodeStart(NbtOps.INSTANCE, Objects.requireNonNull(declaration, "declaration"))
                    .getOrThrow();
            if (encoded.toString().length() > 65_536) {
                throw new IllegalArgumentException("Search extension declaration exceeds codec size limit");
            }
            if (registrations.putIfAbsent(type.id(), new Registration<>(type, encoded.copy(), factory)) != null) {
                throw new IllegalArgumentException("Duplicate recipe search extension: " + type.id());
            }
        }

        synchronized List<Registration<?>> freeze() {
            if (frozen == null) {
                frozen = List.copyOf(registrations.values());
            }
            return frozen;
        }
    }

    private static final class PublicRecipeSearchExtension<D> implements RecipeSearchExtension {

        private final RecipeSearchExtensionId<D> type;
        private final Map<String, RecipeSearchBinding> bindings;

        private PublicRecipeSearchExtension(RecipeSearchExtensionId<D> type, Map<String, RecipeSearchBinding> bindings) {
            this.type = Objects.requireNonNull(type, "type");
            this.bindings = Map.copyOf(bindings);
        }

        @Override
        public ResourceLocation id() {
            return type.id();
        }

        @Override
        public Set<ResourceType> resources() {
            return type.resources();
        }

        @Override
        public RecipeSearchExtensionContract contract() {
            return type.contract();
        }

        @Override
        public boolean applies(String recipeId, MachineRecipe definition) {
            return bindings.containsKey(recipeId);
        }

        @Override
        public RecipeSearchBinding bind(String recipeId, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition) {
            return bindings.get(recipeId);
        }

        @Override
        public boolean indexable(String recipeId, MachineRecipe definition) {
            return true;
        }

        @Override
        public boolean transformsInputs(String recipeId, MachineRecipe definition) {
            return false;
        }

        @Override
        public boolean external() {
            return false;
        }
    }

    record Compilation(
                       List<RecipeSearchExtension> extensions,
                       List<List<RecipeSearchBinding>> bindings,
                       BitSet transformedRanks,
                       BitSet fallbackRanks,
                       Map<String, Set<RecipeResourceRequirements.RequiredHatch>> providerHatches,
                       boolean external) {

        Compilation(List<RecipeSearchExtension> extensions, List<List<RecipeSearchBinding>> bindings, BitSet transformedRanks, BitSet fallbackRanks, boolean external) {
            this(extensions, bindings, transformedRanks, fallbackRanks, Map.of(), external);
        }

        Compilation {
            extensions = List.copyOf(extensions);
            bindings = bindings.stream().map(List::copyOf).toList();
            transformedRanks = (BitSet) transformedRanks.clone();
            fallbackRanks = (BitSet) fallbackRanks.clone();
            providerHatches = freezeProviderHatches(providerHatches);
        }

        Suite bindIndex(ItemRecipeIndex items) {
            var compiled = extensions.stream().map(Compiled::new).toList();
            var fallback = (BitSet) fallbackRanks.clone();
            fallback.or(items.fallbackRanks());
            return new Suite(compiled, transformedRanks, fallback, external);
        }
    }

    record Suite(List<Compiled> extensions, BitSet transformedRanks, BitSet fallbackRanks, boolean external) {

        Suite {
            extensions = List.copyOf(extensions);
            transformedRanks = (BitSet) transformedRanks.clone();
            fallbackRanks = (BitSet) fallbackRanks.clone();
        }

        @Override
        public BitSet transformedRanks() {
            return (BitSet) transformedRanks.clone();
        }

        @Override
        public BitSet fallbackRanks() {
            return (BitSet) fallbackRanks.clone();
        }

        boolean hasTransformedInputs() {
            return !transformedRanks.isEmpty();
        }
    }

    /** Native presence and startup quantity indexes share row and OR semantics. */
    static void requiredItemRows(RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, ObjLongConsumer<RecipeSearchBinding.ItemGroup> rows) {
        if (hasConditionalRule(definition, RecipeModifier.Target.ITEM, RecipeModifier.Io.INPUT)) {
            return;
        }
        IngredientInputsExtension.bindOrdinaryItems(candidate, definition, rows);
        if (definition == null) {
            return;
        }
        for (var group : definition.ingredientArrays().inputs()) {
            if (group.optional() || group.chance() != 1.0D || !group.resource().equals("item") || group.alternatives().stream()
                    .anyMatch(choice -> choice.chance() != 1.0D || !choice.modifiers().isEmpty())) {
                continue;
            }
            var alternatives = group.alternatives().stream().map(IngredientArrayData.Choice::itemMatcher).distinct().toList();
            var matcher = alternatives.size() == 1 ? alternatives.getFirst() : new ItemInputMatcher.AnyOf(alternatives);
            // A union can only prove a shortage below the cheapest alternative. The
            // allocator still chooses one declaration and proves shared capacity.
            long minimum = group.alternatives().stream().mapToLong(IngredientArrayData.Choice::minAmount).min().orElseThrow();
            rows.accept(new RecipeSearchBinding.ItemGroup(group.selector(), matcher), minimum);
        }
    }

    private static final class IngredientInputsExtension implements RecipeSearchExtension {

        IngredientInputsExtension() {}

        @Override
        public RecipeSearchBinding bind(String recipeId, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition) {
            var groups = new ArrayList<RecipeSearchBinding.ItemGroup>();
            var fluids = new ArrayList<RecipeSearchBinding.FluidGroup>();
            var chemicals = new ArrayList<RecipeSearchBinding.ChemicalGroup>();
            var energyHatches = new ArrayList<RecipeSearchBinding.EnergyPort>();
            boolean stableFluids = !hasConditionalRule(definition, RecipeModifier.Target.FLUID, RecipeModifier.Io.INPUT);
            boolean stableChemicals = !hasConditionalRule(
                    definition,
                    RecipeModifier.Target.CHEMICAL,
                    RecipeModifier.Io.INPUT);
            requiredItemRows(candidate, definition, (group, amount) -> groups.add(group));
            if (definition != null) {
                if (definition.energyPerTick() > 0 && !hasConditionalRule(definition, RecipeModifier.Target.ENERGY, RecipeModifier.Io.INPUT)) {
                    energyHatches
                            .add(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, definition.selectors().energyInput()));
                }
                if (definition.energyOutputPerTick() > 0 && !hasConditionalRule(definition, RecipeModifier.Target.ENERGY, RecipeModifier.Io.OUTPUT)) {
                    energyHatches
                            .add(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, definition.selectors().energyOutput()));
                }
                for (var group : definition.ingredientArrays().inputs()) {
                    if (!group.optional() && group.chance() == 1.0D && group.alternatives().stream().allMatch(choice -> choice.chance() == 1.0D) && group.resource().equals("chemical") && stableChemicals && group.alternatives().stream()
                            .allMatch(choice -> choice.checker().isEmpty() && choice.modifiers().isEmpty())) {
                        var alternatives = group.alternatives().stream().map(choice -> choice.chemical().orElseThrow()).distinct()
                                .toList();
                        chemicals.add(new RecipeSearchBinding.ChemicalGroup(group.selector(), alternatives));
                        continue;
                    }
                    if (!group.optional() && group.chance() == 1.0D && group.alternatives().stream().allMatch(choice -> choice.chance() == 1.0D) && group.resource().equals("fluid") && stableFluids && group.alternatives().stream().allMatch(choice -> choice.modifiers().isEmpty())) {
                        var alternatives = group.alternatives().stream()
                                .map(choice -> BuiltInRegistries.FLUID.getKey(choice.fluid().orElseThrow().getFluid())).distinct()
                                .toList();
                        fluids.add(new RecipeSearchBinding.FluidGroup(group.selector(), alternatives));
                    }
                }
            }
            var conditions = new ArrayList<RecipeSearchCondition>();
            groups.forEach(row -> conditions.add(new RecipeSearchCondition.Item(row)));
            fluids.forEach(row -> conditions.add(new RecipeSearchCondition.Fluid(row)));
            chemicals.forEach(row -> conditions.add(new RecipeSearchCondition.Chemical(row)));
            energyHatches.forEach(row -> conditions.add(new RecipeSearchCondition.EnergyPort(row)));
            return new RecipeSearchBinding(RecipeSearchCondition.all(conditions));
        }

        private static void bindOrdinaryItems(RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, ObjLongConsumer<RecipeSearchBinding.ItemGroup> groups) {
            if (candidate == null) {
                return;
            }
            if (definition == null) {
                candidate.inputs().forEach(
                        input -> groups.accept(
                                new RecipeSearchBinding.ItemGroup(
                                        input.key().selector(),
                                        input.key().inputMatcher(),
                                        input.key().ignoresComponents()),
                                input.minimumCount()));
                return;
            }
            // Candidate rows omit tools. Keep the source-row address used by callbacks;
            // a synthetic candidate with a different shape cannot prove these anchors.
            long ordinaryRows = IntStream.range(0, definition.inputs().size())
                    .filter(row -> !definition.itemPayments().isTool(row)).count();
            if (ordinaryRows != candidate.inputs().size()) {
                return;
            }
            var modifiedRows = definition.scriptOptions().itemCallbacks().stream()
                    .filter(binding -> binding.io() == RecipeModifier.Io.INPUT && !binding.modifiers().isEmpty())
                    .map(RecipeScriptOptions.ItemCallbacks::row).collect(Collectors.toSet());
            int candidateRow = 0;
            for (int row = 0; row < definition.inputs().size(); row++) {
                if (definition.itemPayments().isTool(row)) {
                    continue;
                }
                var input = candidate.inputs().get(candidateRow++);
                if (!modifiedRows.contains(row)) {
                    groups.accept(
                            new RecipeSearchBinding.ItemGroup(
                                    input.key().selector(),
                                    input.key().inputMatcher(),
                                    input.key().ignoresComponents()),
                            input.minimumCount());
                }
            }
        }

        @Override
        public ResourceLocation id() {
            return INGREDIENT_INPUTS;
        }

        @Override
        public RecipeSearchExtensionContract contract() {
            return INGREDIENT_INPUTS_CONTRACT;
        }

        @Override
        public Set<ResourceType> resources() {
            return Set.of(ResourceType.ITEM, ResourceType.FLUID, ResourceType.CHEMICAL, ResourceType.ENERGY);
        }

        @Override
        public boolean applies(String recipeId, MachineRecipe definition) {
            return true;
        }

        @Override
        public boolean transformsInputs(String recipeId, MachineRecipe definition) {
            return definition != null && (!definition.ingredientArrays().inputs().isEmpty() || definition.inputs().stream().anyMatch(input -> input.matcher().isPresent()) || definition.scriptOptions().itemCallbacks().stream()
                    .anyMatch(binding -> binding.io() == RecipeModifier.Io.INPUT && !binding.modifiers().isEmpty()));
        }

        @Override
        public boolean indexable(String recipeId, MachineRecipe definition) {
            // The binding contains only independently sound necessary conditions. An
            // empty conjunction is neutral; normal preparation still checks all rows.
            return true;
        }
    }
}
