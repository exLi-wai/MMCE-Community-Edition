package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Immutable alternatives; optional groups add rules only when selected. */
public record IngredientArrayData(List<Group> inputs, List<Group> randomOutputs) {

    public static final IngredientArrayData NONE = new IngredientArrayData(List.of(), List.of());
    public static final Codec<IngredientArrayData> CODEC = Group.CODEC.listOf()
            .xmap(IngredientArrayData::new, IngredientArrayData::inputs);
    public static final MapCodec<IngredientArrayData> MAP_CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                    Group.CODEC.listOf().optionalFieldOf("ingredient_arrays", List.of()).forGetter(IngredientArrayData::inputs),
                    Group.CODEC.listOf().optionalFieldOf("random_item_outputs", List.of())
                            .forGetter(IngredientArrayData::randomOutputs))
                    .apply(instance, IngredientArrayData::new));

    public IngredientArrayData(List<Group> inputs) {
        this(inputs, List.of());
    }

    public IngredientArrayData {
        inputs = List.copyOf(inputs);
        randomOutputs = List.copyOf(randomOutputs);
        randomOutputs.forEach(IngredientArrayData::validateRandomOutput);
    }

    /** Validates a group before it is added to a random-output declaration. */
    public static void validateRandomOutput(Group group) {
        if (!group.resource().equals("item") || group.optional() || group.alternatives().stream().mapToDouble(Choice::chance).sum() <= 0 || group.alternatives().stream()
                .anyMatch(choice -> choice.checker().isPresent() || !choice.match().equals("exact"))) {
            throw new IllegalArgumentException(
                    "Random item outputs require item groups without input checkers or catalyst rules");
        }
    }

    public boolean isEmpty() {
        return inputs.isEmpty();
    }

    public record Group(
                        List<Choice> alternatives,
                        double chance,
                        boolean parallelUnaffected,
                        String selector,
                        boolean optional,
                        List<String> tooltips,
                        List<RecipeModifier> recipeModifiers) {

        public static final Codec<Group> CODEC = RecordCodecBuilder.create(
                instance -> instance.group(
                        UniformItems.ALTERNATIVES.fieldOf("alternatives").forGetter(Group::alternatives),
                        RecipeDecimals.PROBABILITY.optionalFieldOf("chance", 1.0D).forGetter(Group::chance),
                        Codec.BOOL.optionalFieldOf("parallel_unaffected", false).forGetter(Group::parallelUnaffected),
                        Codec.STRING.optionalFieldOf("selector", "").forGetter(Group::selector),
                        Codec.BOOL.optionalFieldOf("optional", false).forGetter(Group::optional),
                        Codec.STRING.listOf().optionalFieldOf("tooltips", List.of()).forGetter(Group::tooltips),
                        RecipeModifier.CODEC.listOf().optionalFieldOf("recipe_modifiers", List.of())
                                .forGetter(Group::recipeModifiers))
                        .apply(instance, Group::new));

        public Group(List<Choice> alternatives, double chance, boolean parallelUnaffected, String selector) {
            this(alternatives, chance, parallelUnaffected, selector, false, List.of(), List.of());
        }

        public Group {
            alternatives = List.copyOf(alternatives);
            tooltips = new RecipeScriptOptions(tooltips, List.of()).tooltips();
            recipeModifiers = List.copyOf(recipeModifiers);
            if (alternatives.isEmpty() || !validChance(chance)) {
                throw new IllegalArgumentException(
                        "Ingredient groups need nonempty alternatives and a probability within 0..1");
            }
            String resource = alternatives.getFirst().resource();
            if (alternatives.stream().anyMatch(choice -> !choice.resource().equals(resource))) {
                throw new IllegalArgumentException("An ingredient group cannot mix item, fluid and chemical candidates");
            }
            if (parallelUnaffected && resource.equals("chemical")) {
                throw new IllegalArgumentException("Chemical ingredient groups do not support fixed parallel quantities");
            }
            if (!optional && (!tooltips.isEmpty() || !recipeModifiers.isEmpty())) {
                throw new IllegalArgumentException("Conditional rules and tooltips require an optional catalyst group");
            }
            selector = ResourceSelector.require(selector);
        }

        public String resource() {
            return alternatives.getFirst().resource();
        }
    }

    /**
     * Large item-only inputs repeat one rule for every distinct item in a source
     * ingredient.
     */
    private record UniformItems(Choice first, List<Item> remaining) {

        private static final Codec<UniformItems> CODEC = RecordCodecBuilder
                .create(
                        instance -> instance
                                .group(
                                        Choice.CODEC.fieldOf("first").forGetter(UniformItems::first),
                                        Codec.lazyInitialized(() -> BuiltInRegistries.ITEM.byNameCodec()).listOf()
                                                .fieldOf("remaining_items").forGetter(UniformItems::remaining))
                                .apply(instance, UniformItems::new));
        private static final Codec<List<Choice>> ALTERNATIVES = Codec.either(Choice.CODEC.listOf(), CODEC).xmap(
                value -> value.map(list -> list, UniformItems::expand),
                choices -> choices.size() < 2 || !canPack(choices) ? Either.left(choices) : Either.right(pack(choices)));

        private static boolean canPack(List<Choice> choices) {
            var first = choices.getFirst();
            var seen = new HashSet<Item>();
            for (var choice : choices) {
                if (!choice.resource().equals("item") || !choice.match().equals("item") || choice.ingredient().isPresent()) {
                    return false;
                }
                var item = choice.item().orElseThrow();
                if (!item.isComponentsPatchEmpty() || !seen.add(item.getItem()) || choice.amount() != first.amount() || choice.chance() != first.chance() || choice.minAmount() != first.minAmount() || choice.maxAmount() != first.maxAmount() || !choice.checker().equals(first.checker()) || !choice.modifiers().equals(first.modifiers()) || choice.allocation() != first.allocation()) {
                    return false;
                }
            }
            return true;
        }

        private static UniformItems pack(List<Choice> choices) {
            return new UniformItems(
                    choices.getFirst(),
                    choices.stream().skip(1).map(choice -> choice.item().orElseThrow().getItem()).toList());
        }

        private List<Choice> expand() {
            var choices = new ArrayList<Choice>(Math.addExact(remaining.size(), 1));
            choices.add(first);
            for (var item : remaining) {
                choices.add(
                        new Choice(
                                "item",
                                RecipeStackPrototype.of(Optional.of(new ItemStack(item)), Optional.empty()),
                                Optional.empty(),
                                first.amount(),
                                first.chance(),
                                first.checker(),
                                first.modifiers(),
                                first.minAmount(),
                                first.maxAmount(),
                                first.match(),
                                Optional.empty(),
                                first.allocation()));
            }
            if (remaining.isEmpty() || !canPack(choices)) {
                throw new IllegalArgumentException("Compressed alternatives require distinct plain items with one rule");
            }
            return choices;
        }
    }

    public record Choice(
                         String resource,
                         RecipeStackPrototype prototype,
                         Optional<ResourceLocation> chemical,
                         long amount,
                         double chance,
                         Optional<ResourceLocation> checker,
                         List<ResourceLocation> modifiers,
                         long minAmount,
                         long maxAmount,
                         String match,
                         Optional<ItemInputMatcher> ingredient,
                         ItemAllocationMode allocation) {

        public static final Codec<Choice> CODEC = RecordCodecBuilder.create(
                instance -> instance
                        .group(
                                Codec.STRING.fieldOf("resource").forGetter(Choice::resource),
                                Codec.lazyInitialized(() -> ItemStack.SINGLE_ITEM_CODEC).optionalFieldOf("item")
                                        .forGetter(choice -> choice.ingredient().isPresent() ? Optional.empty() : choice.item()),
                                Codec.lazyInitialized(() -> FluidStack.CODEC).optionalFieldOf("fluid").forGetter(Choice::fluid),
                                ResourceLocation.CODEC.optionalFieldOf("chemical").forGetter(Choice::chemical),
                                Codec.LONG.fieldOf("amount").forGetter(Choice::amount),
                                RecipeDecimals.PROBABILITY.optionalFieldOf("chance", 1.0D).forGetter(Choice::chance),
                                ResourceLocation.CODEC.optionalFieldOf("checker").forGetter(Choice::checker),
                                ResourceLocation.CODEC.listOf().optionalFieldOf("modifiers", List.of()).forGetter(Choice::modifiers),
                                Codec.LONG.optionalFieldOf("min_amount").forGetter(choice -> Optional.of(choice.minAmount())),
                                Codec.LONG.optionalFieldOf("max_amount").forGetter(choice -> Optional.of(choice.maxAmount())),
                                Codec.STRING.optionalFieldOf("match").forGetter(
                                        choice -> choice.ingredient().isPresent() || choice.match().equals("exact") ? Optional
                                                .empty() : Optional.of(choice.match())),
                                ItemInputMatcher.CODEC.optionalFieldOf("ingredient").forGetter(Choice::ingredient),
                                ItemAllocationMode.CODEC.optionalFieldOf("allocation", ItemAllocationMode.AUTO)
                                        .forGetter(Choice::allocation),
                                RecipeStackPrototype.COMPONENT_OPS.forGetter(ignored -> NbtOps.INSTANCE))
                        .apply(
                                instance,
                                (resource, item, fluid, chemical, amount, chance, checker, modifiers, minimum, maximum, match, ingredient, allocation, ops) -> {
                                    if (ingredient.isPresent() && (item.isPresent() || match.isPresent())) {
                                        throw new IllegalArgumentException("Item ingredient is mutually exclusive with item and match");
                                    }
                                    return new Choice(
                                            resource,
                                            RecipeStackPrototype.of(item, fluid).capture(ops),
                                            chemical,
                                            amount,
                                            chance,
                                            checker,
                                            modifiers,
                                            minimum.orElse(0L),
                                            maximum.orElse(0L),
                                            match.orElse("exact"),
                                            ingredient,
                                            allocation);
                                }));

        public Choice(String resource, RecipeStackPrototype prototype, Optional<ResourceLocation> chemical, long amount, double chance, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers, long minAmount, long maxAmount, String match) {
            this(resource, prototype, chemical, amount, chance, checker, modifiers, minAmount, maxAmount, match,
                    Optional.empty(), ItemAllocationMode.AUTO);
        }

        public Choice(String resource, Optional<ItemStack> item, Optional<FluidStack> fluid, Optional<ResourceLocation> chemical, long amount, double chance, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers) {
            this(resource, item, fluid, chemical, amount, chance, checker, modifiers, 0, 0, "exact");
        }

        public Choice(String resource, Optional<ItemStack> item, Optional<FluidStack> fluid, Optional<ResourceLocation> chemical, long amount, double chance, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers, long minAmount, long maxAmount) {
            this(resource, item, fluid, chemical, amount, chance, checker, modifiers, minAmount, maxAmount, "exact");
        }

        public Choice(String resource, Optional<ItemStack> item, Optional<FluidStack> fluid, Optional<ResourceLocation> chemical, long amount, double chance, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers, long minAmount, long maxAmount, String match) {
            this(resource, RecipeStackPrototype.of(item, fluid), chemical, amount, chance, checker, modifiers, minAmount,
                    maxAmount, match);
        }

        public Choice {
            Objects.requireNonNull(resource, "resource");
            Objects.requireNonNull(prototype, "prototype");
            Objects.requireNonNull(chemical, "chemical");
            Objects.requireNonNull(checker, "checker");
            Objects.requireNonNull(match, "match");
            Objects.requireNonNull(ingredient, "ingredient");
            Objects.requireNonNull(allocation, "allocation");
            if (ingredient.isPresent() && !resource.equals("item")) {
                throw new IllegalArgumentException("Only item choices support an item matcher");
            }
            allocation.effective(checker.isPresent() || !modifiers.isEmpty());
            modifiers = List.copyOf(modifiers);
            if (minAmount == 0 && maxAmount == 0) {
                minAmount = amount;
                maxAmount = amount;
            }
            if (!(ingredient.isPresent() && resource.equals("item") && !prototype.hasFluid() && chemical.isEmpty() || validPrototype(resource, prototype, chemical, amount)) || !validAmountRange(resource, amount, minAmount, maxAmount) || !(match.equals("exact") || resource.equals("item") && match.equals("item")) || !validChance(chance) || !validCallbacks(resource, checker, modifiers)) {
                throw new IllegalArgumentException("Invalid ingredient array candidate");
            }
            if (ingredient.isPresent()) {
                // Legacy Java constructors can carry a display prototype, but matcher
                // membership is the only authority for matching and derived display.
                prototype = RecipeStackPrototype.of(Optional.empty(), Optional.empty());
                match = exactMembers(ingredient.orElseThrow()) ? "exact" : "item";
            }
        }

        private static boolean exactMembers(ItemInputMatcher matcher) {
            return matcher instanceof ItemInputMatcher.Exact || matcher instanceof ItemInputMatcher.AnyOf union && union.values().stream().allMatch(Choice::exactMembers);
        }

        private static boolean validPrototype(String resource, RecipeStackPrototype prototype, Optional<ResourceLocation> chemical, long amount) {
            return switch (resource) {
                case "item" -> prototype.hasItem() && chemical.isEmpty();
                case "fluid" -> prototype.hasFluid() && chemical.isEmpty() && amount <= Integer.MAX_VALUE;
                case "chemical" -> chemical.isPresent() && !prototype.hasItem() && !prototype.hasFluid();
                default -> false;
            };
        }

        private static boolean validAmountRange(String resource, long amount, long minimum, long maximum) {
            return amount >= 1 && minimum >= 0 && maximum >= minimum && amount == maximum && (resource.equals("item") || minimum == amount && maximum == amount);
        }

        private static boolean validCallbacks(String resource, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers) {
            return modifiers.stream().distinct().count() == modifiers.size() && (resource.equals("item") || checker.isEmpty() && modifiers.isEmpty());
        }

        public Choice capture(HolderLookup.Provider registries) {
            var captured = prototype.capture(registries);
            var capturedMatcher = ingredient.map(value -> value.capture(registries));
            return captured == prototype && capturedMatcher.orElse(null) == ingredient.orElse(null) ? this : new Choice(
                    resource,
                    captured,
                    chemical,
                    amount,
                    chance,
                    checker,
                    modifiers,
                    minAmount,
                    maxAmount,
                    match,
                    capturedMatcher,
                    allocation);
        }

        public Optional<ItemStack> item() {
            if (ingredient.isPresent()) {
                var candidates = ingredient.orElseThrow().candidates();
                return candidates.isEmpty() ? Optional.empty() : Optional.of(candidates.getFirst());
            }
            return prototype.item();
        }

        public Optional<FluidStack> fluid() {
            return prototype.fluid();
        }

        public ItemInputMatcher itemMatcher() {
            return ingredient.orElseGet(
                    () -> match.equals("item") ? new ItemInputMatcher.ItemId(
                            BuiltInRegistries.ITEM.getKey(item().orElseThrow().getItem())) : new ItemInputMatcher.Exact(prototype));
        }

        public Choice withMatcher(ItemInputMatcher matcher) {
            return new Choice(
                    resource,
                    RecipeStackPrototype.of(Optional.empty(), Optional.empty()),
                    chemical,
                    amount,
                    chance,
                    checker,
                    modifiers,
                    minAmount,
                    maxAmount,
                    match,
                    Optional.of(matcher),
                    allocation);
        }

        public Choice withAllocation(ItemAllocationMode mode) {
            return new Choice(
                    resource,
                    prototype,
                    chemical,
                    amount,
                    chance,
                    checker,
                    modifiers,
                    minAmount,
                    maxAmount,
                    match,
                    ingredient,
                    mode);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Choice value)) {
                return false;
            }
            return resource.equals(value.resource) && amount == value.amount && minAmount == value.minAmount && maxAmount == value.maxAmount && chance == value.chance && chemical.equals(value.chemical) && checker.equals(value.checker) && modifiers.equals(value.modifiers) && match.equals(value.match) && ingredient.equals(value.ingredient) && allocation == value.allocation && prototype.equals(value.prototype);
        }

        @Override
        public int hashCode() {
            return Objects.hash(
                    resource,
                    amount,
                    minAmount,
                    maxAmount,
                    chance,
                    chemical,
                    checker,
                    modifiers,
                    match,
                    prototype,
                    ingredient,
                    allocation);
        }
    }

    private static boolean validChance(double chance) {
        return Double.isFinite(chance) && chance >= 0 && chance <= 1;
    }
}
