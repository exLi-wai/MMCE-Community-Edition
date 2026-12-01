package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.ResourceSelector;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

/** Immutable alternatives; optional groups add rules only when selected. */
public record IngredientArrayData(List<Group> inputs, List<Group> randomOutputs) {
  public static final int MAX_GROUPS = 64;
  public static final int MAX_ALTERNATIVES = 256;
  public static final int MAX_UNIFORM_ITEMS = 16_384;
  public static final IngredientArrayData NONE = new IngredientArrayData(List.of(), List.of());
  public static final Codec<IngredientArrayData> CODEC = Group.CODEC.listOf().xmap(IngredientArrayData::new, IngredientArrayData::inputs);
  public static final MapCodec<IngredientArrayData> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
          Group.CODEC.listOf().optionalFieldOf("ingredient_arrays", List.of()).forGetter(IngredientArrayData::inputs),
          Group.CODEC.listOf().optionalFieldOf("random_item_outputs", List.of()).forGetter(IngredientArrayData::randomOutputs))
          .apply(instance, IngredientArrayData::new));

  public IngredientArrayData(List<Group> inputs) {
    this(inputs, List.of());
  }

  public IngredientArrayData {
    inputs = List.copyOf(inputs);
    randomOutputs = List.copyOf(randomOutputs);
    if (inputs.size() > MAX_GROUPS || randomOutputs.size() > MAX_GROUPS) {
      throw new IllegalArgumentException("Too many ingredient array input groups");
    }
    randomOutputs.forEach(IngredientArrayData::validateRandomOutput);
  }

  /** Validates a group before it is added to a random-output declaration. */
  public static void validateRandomOutput(Group group) {
    if (!group.resource().equals("item")
        || group.optional()
        || group.alternatives().stream().mapToDouble(Choice::chance).sum() <= 0
        || group.alternatives().stream().anyMatch(choice -> choice.checker().isPresent() || !choice.match().equals("exact"))) {
      throw new IllegalArgumentException("Random item outputs require item groups without input checkers or catalyst rules");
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
            Codec.DOUBLE.optionalFieldOf("chance", 1.0D).forGetter(Group::chance),
            Codec.BOOL.optionalFieldOf("parallel_unaffected", false).forGetter(Group::parallelUnaffected),
            Codec.STRING.optionalFieldOf("selector", "").forGetter(Group::selector),
            Codec.BOOL.optionalFieldOf("optional", false).forGetter(Group::optional),
            Codec.STRING.listOf().optionalFieldOf("tooltips", List.of()).forGetter(Group::tooltips),
            RecipeModifier.CODEC.listOf().optionalFieldOf("recipe_modifiers", List.of()).forGetter(Group::recipeModifiers))
            .apply(instance, Group::new));

    public Group(List<Choice> alternatives, double chance, boolean parallelUnaffected, String selector) {
      this(alternatives, chance, parallelUnaffected, selector, false, List.of(), List.of());
    }

    public Group {
      alternatives = List.copyOf(alternatives);
      tooltips = new RecipeScriptOptions(tooltips, List.of()).tooltips();
      recipeModifiers = List.copyOf(recipeModifiers);
      if (alternatives.isEmpty() || alternatives.size() > MAX_UNIFORM_ITEMS || !validChance(chance)) {
        throw new IllegalArgumentException("Ingredient groups need bounded alternatives and a probability within 0..1");
      }
      if (alternatives.size() > MAX_ALTERNATIVES) {
        UniformItems.validate(alternatives);
      }
      String resource = alternatives.getFirst().resource();
      if (alternatives.stream().anyMatch(choice -> !choice.resource().equals(resource))) {
        throw new IllegalArgumentException("An ingredient group cannot mix item, fluid and chemical candidates");
      }
      if (parallelUnaffected && resource.equals("chemical")) {
        throw new IllegalArgumentException("Chemical ingredient groups do not support fixed parallel quantities");
      }
      if (recipeModifiers.size() > 256 || !optional && (!tooltips.isEmpty() || !recipeModifiers.isEmpty())) {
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
    private static final Codec<UniformItems> CODEC = RecordCodecBuilder.create(
        instance -> instance.group(
            Choice.CODEC.fieldOf("first").forGetter(UniformItems::first),
            Codec.lazyInitialized(() -> BuiltInRegistries.ITEM.byNameCodec()).listOf(MAX_ALTERNATIVES, MAX_UNIFORM_ITEMS - 1).fieldOf("remaining_items").forGetter(UniformItems::remaining))
            .apply(instance, UniformItems::new));
    private static final Codec<List<Choice>> ALTERNATIVES = Codec
        .either(Choice.CODEC.listOf(1, MAX_ALTERNATIVES), CODEC).xmap(
            value -> value.map(list -> list, UniformItems::expand),
            choices -> choices.size() <= MAX_ALTERNATIVES ? Either.left(choices) : Either.right(pack(choices)));

    private static void validate(List<Choice> choices) {
      var first = choices.getFirst();
      var seen = new HashSet<Item>();
      for (var choice : choices) {
        var item = choice.item().orElseThrow(() -> new IllegalArgumentException("Large ingredient groups require items"));
        if (!choice.match().equals("item")
            || !item.isComponentsPatchEmpty()
            || !seen.add(item.getItem())
            || choice.amount() != first.amount()
            || choice.chance() != first.chance()
            || choice.minAmount() != first.minAmount()
            || choice.maxAmount() != first.maxAmount()
            || !choice.checker().equals(first.checker())
            || !choice.modifiers().equals(first.modifiers())) {
          throw new IllegalArgumentException(
              "Large ingredient groups require distinct item identities with the same input rule");
        }
      }
    }

    private static UniformItems pack(List<Choice> choices) {
      return new UniformItems(
          choices.getFirst(),
          choices.stream().skip(1).map(choice -> choice.item().orElseThrow().getItem()).toList());
    }

    private List<Choice> expand() {
      var choices = new ArrayList<Choice>(remaining.size() + 1);
      choices.add(first);
      for (var item : remaining) {
        choices.add(
            new Choice(
                "item",
                Optional.of(new ItemStack(item)),
                Optional.empty(),
                Optional.empty(),
                first.amount(),
                first.chance(),
                first.checker(),
                first.modifiers(),
                first.minAmount(),
                first.maxAmount(),
                first.match()));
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
      String match) {
    public static final Codec<Choice> CODEC = RecordCodecBuilder.create(instance -> instance
            .group(
                Codec.STRING.fieldOf("resource").forGetter(Choice::resource),
                Codec.lazyInitialized(() -> ItemStack.SINGLE_ITEM_CODEC).optionalFieldOf("item").forGetter(Choice::item),
                Codec.lazyInitialized(() -> FluidStack.CODEC).optionalFieldOf("fluid").forGetter(Choice::fluid),
                ResourceLocation.CODEC.optionalFieldOf("chemical").forGetter(Choice::chemical),
                Codec.LONG.fieldOf("amount").forGetter(Choice::amount),
                Codec.DOUBLE.optionalFieldOf("chance", 1.0D).forGetter(Choice::chance),
                ResourceLocation.CODEC.optionalFieldOf("checker").forGetter(Choice::checker),
                ResourceLocation.CODEC.listOf().optionalFieldOf("modifiers", List.of()).forGetter(Choice::modifiers),
                Codec.LONG.optionalFieldOf("min_amount").forGetter(choice -> Optional.of(choice.minAmount())),
                Codec.LONG.optionalFieldOf("max_amount").forGetter(choice -> Optional.of(choice.maxAmount())),
                Codec.STRING.optionalFieldOf("match", "exact").forGetter(Choice::match),
                RecipeStackPrototype.COMPONENT_OPS.forGetter(ignored -> NbtOps.INSTANCE))
            .apply(instance, (resource, item, fluid, chemical, amount, chance, checker, modifiers, minimum, maximum, match, ops)
                    -> new Choice(
                    resource,
                    RecipeStackPrototype.of(item, fluid).capture(ops),
                    chemical,
                    amount,
                    chance,
                    checker,
                    modifiers,
                    minimum.orElse(0L),
                    maximum.orElse(0L),
                    match)));

    public Choice(String resource, Optional<ItemStack> item, Optional<FluidStack> fluid, Optional<ResourceLocation> chemical, long amount, double chance, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers) {
      this(resource, item, fluid, chemical, amount, chance, checker, modifiers, 0, 0, "exact");
    }

    public Choice(String resource, Optional<ItemStack> item, Optional<FluidStack> fluid, Optional<ResourceLocation> chemical, long amount, double chance, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers, long minAmount, long maxAmount) {
      this(resource, item, fluid, chemical, amount, chance, checker, modifiers, minAmount, maxAmount, "exact");
    }

    public Choice(String resource, Optional<ItemStack> item, Optional<FluidStack> fluid, Optional<ResourceLocation> chemical, long amount, double chance, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers, long minAmount, long maxAmount, String match) {
      this(resource, RecipeStackPrototype.of(item, fluid), chemical, amount, chance, checker, modifiers, minAmount, maxAmount, match);
    }

    public Choice {
      Objects.requireNonNull(resource, "resource");
      Objects.requireNonNull(prototype, "prototype");
      Objects.requireNonNull(chemical, "chemical");
      Objects.requireNonNull(checker, "checker");
      Objects.requireNonNull(match, "match");
      modifiers = List.copyOf(modifiers);
      if (minAmount == 0 && maxAmount == 0) {
        minAmount = amount;
        maxAmount = amount;
      }
      if (!validPrototype(resource, prototype, chemical, amount)
          || !validAmountRange(resource, amount, minAmount, maxAmount)
          || !(match.equals("exact") || resource.equals("item") && match.equals("item"))
          || !validChance(chance)
          || !validCallbacks(resource, checker, modifiers)) {
        throw new IllegalArgumentException("Invalid ingredient array candidate");
      }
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
      return amount >= 1
          && minimum >= 0
          && maximum >= minimum
          && amount == maximum
          && (resource.equals("item") || minimum == amount && maximum == amount);
    }

    private static boolean validCallbacks(String resource, Optional<ResourceLocation> checker, List<ResourceLocation> modifiers) {
      return modifiers.size() <= RecipeScriptOptions.MAX_ROW_MODIFIERS
          && modifiers.stream().distinct().count() == modifiers.size()
          && (resource.equals("item") || checker.isEmpty() && modifiers.isEmpty());
    }

    public Choice capture(HolderLookup.Provider registries) {
      var captured = prototype.capture(registries);
      return captured == prototype ? this : new Choice(
          resource,
          captured,
          chemical,
          amount,
          chance,
          checker,
          modifiers,
          minAmount,
          maxAmount,
          match
      );
    }

    public Optional<ItemStack> item() {
      return prototype.item();
    }

    public Optional<FluidStack> fluid() {
      return prototype.fluid();
    }

    @Override
    public boolean equals(Object other) {
      if (!(other instanceof Choice value)) {
        return false;
      }
      return resource.equals(value.resource)
          && amount == value.amount
          && minAmount == value.minAmount
          && maxAmount == value.maxAmount
          && chance == value.chance
          && chemical.equals(value.chemical)
          && checker.equals(value.checker)
          && modifiers.equals(value.modifiers)
          && match.equals(value.match)
          && prototype.equals(value.prototype);
    }

    @Override
    public int hashCode() {
      return Objects.hash(resource, amount, minAmount, maxAmount, chance, chemical, checker, modifiers, match, prototype);
    }
  }

  private static boolean validChance(double chance) {
    return Double.isFinite(chance) && chance >= 0 && chance <= 1;
  }
}
