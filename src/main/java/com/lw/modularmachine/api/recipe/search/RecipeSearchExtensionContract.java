package com.lw.modularmachine.api.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.ExtraCodecs;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Bounded, data-only description of the proof an extension gives to the
 * recipe-search compiler.
 *
 * <p>
 * The description never grants access to inventories or to an index
 * implementation. It tells the core which matcher shape is being described,
 * which resource domains are read, and whether the necessary conditions are a
 * sound exclusion proof. A conservative declaration is always allowed to fall
 * back to the authoritative matcher.
 * </p>
 */
public record RecipeSearchExtensionContract(
                                            MatcherSemantics matcher,
                                            Proof proof,
                                            Set<ResourceType> resources,
                                            List<RequiredCondition> necessaryConditions,
                                            Set<MatcherSemantics> groupings) {

    public static final Codec<RecipeSearchExtensionContract> CODEC = RecordCodecBuilder.create(
            instance -> instance.group(
                    Codec.STRING.xmap(MatcherSemantics::valueOf, MatcherSemantics::name).fieldOf("matcher")
                            .forGetter(RecipeSearchExtensionContract::matcher),
                    Codec.STRING.xmap(Proof::valueOf, Proof::name).fieldOf("proof")
                            .forGetter(RecipeSearchExtensionContract::proof),
                    ExtraCodecs.nonEmptyList(ResourceTypeCodec.CODEC.listOf()).xmap(Set::copyOf, List::copyOf)
                            .fieldOf("resources").forGetter(RecipeSearchExtensionContract::resources),
                    RequiredCondition.CODEC.listOf().fieldOf("necessary_conditions")
                            .forGetter(RecipeSearchExtensionContract::necessaryConditions),
                    Codec.STRING.xmap(MatcherSemantics::valueOf, MatcherSemantics::name).listOf(0, 2)
                            .xmap(Set::copyOf, List::copyOf).optionalFieldOf("groupings")
                            .forGetter(contract -> Optional.of(contract.groupings())))
                    .apply(
                            instance,
                            (matcher, proof, resources, conditions, groupings) -> new RecipeSearchExtensionContract(
                                    matcher,
                                    proof,
                                    resources,
                                    conditions,
                                    groupings.orElseGet(() -> defaultGroupings(matcher)))));

    /** Shorthand for a contract with one declared row relation. */
    public RecipeSearchExtensionContract(MatcherSemantics matcher, Proof proof, Set<ResourceType> resources, List<RequiredCondition> necessaryConditions) {
        this(matcher, proof, resources, necessaryConditions, defaultGroupings(matcher));
    }

    public RecipeSearchExtensionContract {
        matcher = Objects.requireNonNull(matcher, "matcher");
        proof = Objects.requireNonNull(proof, "proof");
        resources = Set.copyOf(Objects.requireNonNull(resources, "resources"));
        necessaryConditions = List.copyOf(Objects.requireNonNull(necessaryConditions, "necessaryConditions"));
        groupings = Set.copyOf(Objects.requireNonNull(groupings, "groupings"));
        if (resources.isEmpty()) {
            throw new IllegalArgumentException("A search extension needs nonempty resource domains");
        }
        if (groupings.size() > 2 || groupings.stream().anyMatch(value -> value != MatcherSemantics.AND && value != MatcherSemantics.OR)) {
            throw new IllegalArgumentException("Search extension groupings must be bounded AND/OR operations");
        }
        for (var condition : necessaryConditions) {
            if (!resources.contains(condition.resource())) {
                throw new IllegalArgumentException("Necessary condition uses an undeclared resource: " + condition.resource());
            }
        }
    }

    /** A contract whose conditions may only be used for authoritative fallback. */
    public static RecipeSearchExtensionContract conservative(Set<ResourceType> resources) {
        return new RecipeSearchExtensionContract(
                MatcherSemantics.CUSTOM,
                Proof.CONSERVATIVE,
                resources,
                List.of(),
                Set.of());
    }

    private static Set<MatcherSemantics> defaultGroupings(MatcherSemantics matcher) {
        return matcher == MatcherSemantics.AND || matcher == MatcherSemantics.OR ? Set.of(matcher) : Set.of();
    }

    /**
     * Whether a compiled per-recipe query is allowed to exclude that recipe.
     * Conservative declarations may still expose a query for diagnostics or
     * ordering, but it is never an exclusion proof.
     */
    public boolean canExclude(RecipeSearchBinding binding, boolean compiledIndexable) {
        return compiledIndexable && supports(binding);
    }

    /**
     * Checks that a recipe binding uses only condition forms declared by this
     * contract. A sound empty conjunction is neutral and leaves other independent
     * indexes intact.
     */
    public boolean supports(RecipeSearchBinding binding) {
        if (proof != Proof.SOUND || matcher == MatcherSemantics.CUSTOM || resources.isEmpty() || !Set.of(ResourceType.ITEM, ResourceType.FLUID, ResourceType.CHEMICAL, ResourceType.ENERGY)
                .containsAll(resources)) {
            return false;
        }
        if (necessaryConditions.stream().anyMatch(
                condition -> !(condition instanceof ResourcePresence itemPresence && itemPresence.resource() == ResourceType.ITEM) && !(condition instanceof ResourcePresence fluidPresence && fluidPresence.resource() == ResourceType.FLUID) && !(condition instanceof ResourcePresence chemicalPresence && chemicalPresence.resource() == ResourceType.CHEMICAL) && !(condition instanceof ItemMatcherLanguage) && !(condition instanceof FluidIdentityLanguage) && !(condition instanceof ChemicalIdentityLanguage) && !(condition instanceof EnergyHatchLanguage))) {
            return false;
        }
        var language = necessaryConditions.stream().filter(ItemMatcherLanguage.class::isInstance)
                .map(ItemMatcherLanguage.class::cast).findFirst().orElse(null);
        boolean hasFluidLanguage = necessaryConditions.stream().anyMatch(FluidIdentityLanguage.class::isInstance);
        boolean hasChemicalLanguage = necessaryConditions.stream().anyMatch(ChemicalIdentityLanguage.class::isInstance);
        boolean hasEnergyLanguage = necessaryConditions.stream().anyMatch(EnergyHatchLanguage.class::isInstance);
        boolean itemPresence = declaresPresence(ResourceType.ITEM);
        boolean fluidPresence = declaresPresence(ResourceType.FLUID);
        boolean chemicalPresence = declaresPresence(ResourceType.CHEMICAL);
        return supports(
                binding.condition(),
                language,
                hasFluidLanguage,
                hasChemicalLanguage,
                hasEnergyLanguage,
                itemPresence,
                fluidPresence,
                chemicalPresence);
    }

    private boolean supports(
                             @Nullable RecipeSearchCondition condition,
                             @Nullable ItemMatcherLanguage itemLanguage,
                             boolean fluidLanguage,
                             boolean chemicalLanguage,
                             boolean energyLanguage,
                             boolean itemPresence,
                             boolean fluidPresence,
                             boolean chemicalPresence) {
        if (condition == null) {
            return false;
        }
        return switch (condition) {
            case RecipeSearchCondition.All all -> groupings.contains(MatcherSemantics.AND) && all.conditions().stream().allMatch(
                    child -> supports(
                            child,
                            itemLanguage,
                            fluidLanguage,
                            chemicalLanguage,
                            energyLanguage,
                            itemPresence,
                            fluidPresence,
                            chemicalPresence));
            case RecipeSearchCondition.Any any -> groupings.contains(MatcherSemantics.OR) && any.conditions().stream().allMatch(
                    child -> supports(
                            child,
                            itemLanguage,
                            fluidLanguage,
                            chemicalLanguage,
                            energyLanguage,
                            itemPresence,
                            fluidPresence,
                            chemicalPresence));
            case RecipeSearchCondition.Item item -> resources.contains(ResourceType.ITEM) && itemPresence && itemLanguage != null && itemLanguage.supports(item.requirement().matcher());
            case RecipeSearchCondition.Fluid ignored -> resources.contains(ResourceType.FLUID) && fluidPresence && fluidLanguage;
            case RecipeSearchCondition.Chemical ignored -> resources.contains(ResourceType.CHEMICAL) && chemicalPresence && chemicalLanguage;
            case RecipeSearchCondition.EnergyPort ignored -> resources.contains(ResourceType.ENERGY) && energyLanguage;
            case RecipeSearchCondition.Unsupported ignored -> false;
        };
    }

    private boolean declaresPresence(ResourceType resource) {
        return necessaryConditions.stream()
                .anyMatch(condition -> condition instanceof ResourcePresence presence && presence.resource() == resource);
    }

    public enum MatcherSemantics {
        EXACT,
        OR,
        AND,
        CUSTOM
    }

    /** Whether the declared conditions can soundly exclude a candidate. */
    public enum Proof {
        SOUND,
        CONSERVATIVE
    }

    /** A data-only necessary condition understood by the core compiler. */
    public sealed interface RequiredCondition permits ResourcePresence, ItemMatcher, ItemMatcherLanguage,
                                              FluidIdentityLanguage, ChemicalIdentityLanguage, EnergyHatchLanguage {

        Codec<RequiredCondition> CODEC = Codec.STRING.dispatch("kind", RequiredCondition::kind, RequiredCondition::codec);

        ResourceType resource();

        String kind();

        private static MapCodec<? extends RequiredCondition> codec(String kind) {
            return switch (kind) {
                case "resource_presence" -> ResourcePresence.CODEC;
                case "item_matcher" -> ItemMatcher.CODEC;
                case "item_matcher_language" -> ItemMatcherLanguage.CODEC;
                case "fluid_identity_language" -> FluidIdentityLanguage.CODEC;
                case "chemical_identity_language" -> ChemicalIdentityLanguage.CODEC;
                case "energy_port_language" -> EnergyHatchLanguage.CODEC;
                default -> throw new IllegalArgumentException("Unknown recipe search condition: " + kind);
            };
        }
    }

    /** Requires at least one captured value in a resource domain. */
    public record ResourcePresence(ResourceType resource) implements RequiredCondition {

        private static final MapCodec<ResourcePresence> CODEC = ResourceTypeCodec.CODEC
                .xmap(ResourcePresence::new, ResourcePresence::resource).fieldOf("resource");

        public ResourcePresence {
            Objects.requireNonNull(resource, "resource");
        }

        @Override
        public String kind() {
            return "resource_presence";
        }
    }

    /**
     * Declares an immutable item matcher without exposing an internal posting
     * index.
     */
    public record ItemMatcher(ItemInputMatcher matcher) implements RequiredCondition {

        private static final MapCodec<ItemMatcher> CODEC = ItemInputMatcher.CODEC
                .xmap(ItemMatcher::new, ItemMatcher::matcher).fieldOf("matcher");

        public ItemMatcher {
            Objects.requireNonNull(matcher, "matcher");
        }

        @Override
        public ResourceType resource() {
            return ResourceType.ITEM;
        }

        @Override
        public String kind() {
            return "item_matcher";
        }
    }

    /** Declares which closed item matcher forms a per-recipe binding may use. */
    public record ItemMatcherLanguage(Set<MatcherKind> kinds) implements RequiredCondition {

        private static final MapCodec<ItemMatcherLanguage> CODEC = MatcherKind.CODEC.listOf(1, 4)
                .xmap(values -> new ItemMatcherLanguage(Set.copyOf(values)), value -> List.copyOf(value.kinds()))
                .fieldOf("kinds");

        public ItemMatcherLanguage {
            kinds = Set.copyOf(Objects.requireNonNull(kinds, "kinds"));
            if (kinds.isEmpty()) {
                throw new IllegalArgumentException("Item matcher language cannot be empty");
            }
        }

        @Override
        public ResourceType resource() {
            return ResourceType.ITEM;
        }

        @Override
        public String kind() {
            return "item_matcher_language";
        }

        boolean supports(ItemInputMatcher matcher) {
            return switch (matcher) {
                case ItemInputMatcher.Exact ignored -> kinds.contains(MatcherKind.EXACT);
                case ItemInputMatcher.ItemId ignored -> kinds.contains(MatcherKind.ITEM);
                case ItemInputMatcher.Tag ignored -> kinds.contains(MatcherKind.TAG);
                case ItemInputMatcher.AnyOf union -> kinds.contains(MatcherKind.ANY_OF) && union.values().stream().allMatch(this::supports);
            };
        }
    }

    /** Declares the coarse fluid identities allowed in bound alternatives. */
    public record FluidIdentityLanguage() implements RequiredCondition {

        private static final MapCodec<FluidIdentityLanguage> CODEC = Codec.unit(FluidIdentityLanguage::new)
                .fieldOf("fluid");

        @Override
        public ResourceType resource() {
            return ResourceType.FLUID;
        }

        @Override
        public String kind() {
            return "fluid_identity_language";
        }
    }

    /**
     * Declares the chemical identities allowed in bound alternatives, without an
     * integration registry.
     */
    public record ChemicalIdentityLanguage() implements RequiredCondition {

        private static final MapCodec<ChemicalIdentityLanguage> CODEC = Codec.unit(ChemicalIdentityLanguage::new)
                .fieldOf("chemical");

        @Override
        public ResourceType resource() {
            return ResourceType.CHEMICAL;
        }

        @Override
        public String kind() {
            return "chemical_identity_language";
        }
    }

    /**
     * Declares only input/output energy hatch identities, independent of all FE
     * quantities.
     */
    public record EnergyHatchLanguage() implements RequiredCondition {

        private static final MapCodec<EnergyHatchLanguage> CODEC = Codec.unit(EnergyHatchLanguage::new)
                .fieldOf("energy_port");

        @Override
        public ResourceType resource() {
            return ResourceType.ENERGY;
        }

        @Override
        public String kind() {
            return "energy_port_language";
        }
    }

    public enum MatcherKind {

        EXACT,
        ITEM,
        TAG,
        ANY_OF;

        private static final Codec<MatcherKind> CODEC = Codec.STRING.xmap(MatcherKind::valueOf, MatcherKind::name);
    }

    private static final class ResourceTypeCodec {

        private static final Codec<ResourceType> CODEC = ResourceLocation.CODEC.flatXmap(
                id -> Arrays.stream(ResourceType.values()).filter(type -> type.id().equals(id)).findFirst()
                        .map(DataResult::success)
                        .orElseGet(() -> DataResult.error(() -> "Unknown recipe search resource type: " + id)),
                type -> DataResult.success(type.id()));
    }
}
