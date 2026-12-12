package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/** Immutable data description for one factory upgrade item/effect. */
public record UpgradeEntry(
    ResourceLocation id,
    int parallelAdd,
    int speedNumerator,
    int speedDenominator,
    int energyNumerator,
    int energyDenominator,
    int fluidNumerator,
    int fluidDenominator,
    List<RecipeModifier> recipeModifiers,
    List<UpgradeModifierRule> fixedModifiers) {
  public static final int MAX_RATIO_COMPONENT = 1_000_000;

  public UpgradeEntry(ResourceLocation id, int parallelAdd, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator, List<RecipeModifier> recipeModifiers) {
    this(id, parallelAdd, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
        fluidDenominator, recipeModifiers, List.of());
  }

  public UpgradeEntry(ResourceLocation id, int parallelAdd, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator) {
    this(id, parallelAdd, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
        fluidDenominator, List.of());
  }

  public UpgradeEntry {
    Objects.requireNonNull(id, "id");
    recipeModifiers = List.copyOf(recipeModifiers);
    fixedModifiers = List.copyOf(fixedModifiers);
    new RecipeModifiers(recipeModifiers);
    if (fixedModifiers.size() > RecipeModifiers.MAX_RULES) {
      throw new IllegalArgumentException("Too many keyed upgrade recipe modifiers");
    }
    if (parallelAdd < 0
        || speedNumerator < 1
        || speedDenominator < 1
        || energyNumerator < 1
        || energyDenominator < 1
        || fluidNumerator < 1
        || fluidDenominator < 1
        || speedNumerator > MAX_RATIO_COMPONENT
        || speedDenominator > MAX_RATIO_COMPONENT
        || energyNumerator > MAX_RATIO_COMPONENT
        || energyDenominator > MAX_RATIO_COMPONENT
        || fluidNumerator > MAX_RATIO_COMPONENT
        || fluidDenominator > MAX_RATIO_COMPONENT) {
      throw new IllegalArgumentException("Invalid factory upgrade entry");
    }
  }

  public UpgradeEntry multipliedBy(int count) {
    if (count < 1 || count > 256) {
      throw new IllegalArgumentException("Upgrade stack count outside supported bound");
    }
    int parallel = Math.multiplyExact(parallelAdd, count);
    if ((long) recipeModifiers.size() * count > RecipeModifiers.MAX_RULES) {
      throw new IllegalArgumentException("Too many stacked upgrade recipe modifiers");
    }
    var rules = new ArrayList<RecipeModifier>();
    int speedNum = 1;
    int speedDen = 1;
    int energyNum = 1;
    int energyDen = 1;
    int fluidNum = 1;
    int fluidDen = 1;
    for (int index = 0; index < count; index++) {
      rules.addAll(recipeModifiers);
      speedNum = Math.multiplyExact(speedNum, speedNumerator);
      speedDen = Math.multiplyExact(speedDen, speedDenominator);
      energyNum = Math.multiplyExact(energyNum, energyNumerator);
      energyDen = Math.multiplyExact(energyDen, energyDenominator);
      fluidNum = Math.multiplyExact(fluidNum, fluidNumerator);
      fluidDen = Math.multiplyExact(fluidDen, fluidDenominator);
    }

    return new UpgradeEntry(
        id,
        parallel,
        speedNum,
        speedDen,
        energyNum,
        energyDen,
        fluidNum,
        fluidDen,
        rules,
        fixedModifiers.stream().map(rule -> rule.multipliedBy(count)).toList());
  }

  public UpgradeEntry withRecipeModifiers(List<RecipeModifier> rules) {
    return new UpgradeEntry(
        id,
        parallelAdd,
        speedNumerator,
        speedDenominator,
        energyNumerator,
        energyDenominator,
        fluidNumerator,
        fluidDenominator,
        rules,
        fixedModifiers);
  }

  public UpgradeEntry withFixedModifiers(List<UpgradeModifierRule> rules) {
    return new UpgradeEntry(
        id,
        parallelAdd,
        speedNumerator,
        speedDenominator,
        energyNumerator,
        energyDenominator,
        fluidNumerator,
        fluidDenominator,
        recipeModifiers,
        rules);
  }

  public UpgradeSnapshot snapshot(long revision) {
    return new UpgradeSnapshot(
        revision,
        Math.addExact(1, parallelAdd),
        speedNumerator,
        speedDenominator,
        energyNumerator,
        energyDenominator,
        fluidNumerator,
        fluidDenominator,
        recipeModifiers,
        fixedModifiers);
  }
}
