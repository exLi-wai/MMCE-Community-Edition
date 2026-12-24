package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.ModifierSequence;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;
import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.List;
import java.util.Objects;

/** Immutable data description for one factory upgrade item/effect. */
public record UpgradeEntry(
                           ResourceLocation id,
                           int parallelAdd,
                           UpgradeRatio speed,
                           UpgradeRatio energy,
                           UpgradeRatio fluid,
                           List<RecipeModifier> recipeModifiers,
                           List<UpgradeModifierRule> fixedModifiers) {

    @HideFromJS
    public UpgradeEntry(ResourceLocation id, int parallelAdd, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator, List<RecipeModifier> recipeModifiers, List<UpgradeModifierRule> fixedModifiers) {
        this(id, parallelAdd, UpgradeRatio.of(speedNumerator, speedDenominator),
                UpgradeRatio.of(energyNumerator, energyDenominator), UpgradeRatio.of(fluidNumerator, fluidDenominator),
                recipeModifiers, fixedModifiers);
    }

    @HideFromJS
    public UpgradeEntry(ResourceLocation id, int parallelAdd, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator, List<RecipeModifier> recipeModifiers) {
        this(id, parallelAdd, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
                fluidDenominator, recipeModifiers, List.of());
    }

    @HideFromJS
    public UpgradeEntry(ResourceLocation id, int parallelAdd, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator) {
        this(id, parallelAdd, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
                fluidDenominator, List.of());
    }

    // Keep the primitive Java signatures, but never let the script bridge narrow
    // arguments before the checked conversion.
    public UpgradeEntry(ResourceLocation id, ScriptArgument parallelAdd, Object speedNumerator, Object speedDenominator, Object energyNumerator, Object energyDenominator, Object fluidNumerator, Object fluidDenominator) {
        this(id, parallelAdd, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
                fluidDenominator, List.of(), List.of());
    }

    public UpgradeEntry(ResourceLocation id, ScriptArgument parallelAdd, Object speedNumerator, Object speedDenominator, Object energyNumerator, Object energyDenominator, Object fluidNumerator, Object fluidDenominator, List<RecipeModifier> recipeModifiers) {
        this(id, parallelAdd, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
                fluidDenominator, recipeModifiers, List.of());
    }

    public UpgradeEntry(ResourceLocation id, ScriptArgument parallelAdd, Object speedNumerator, Object speedDenominator, Object energyNumerator, Object energyDenominator, Object fluidNumerator, Object fluidDenominator, List<RecipeModifier> recipeModifiers, List<UpgradeModifierRule> fixedModifiers) {
        this(id, parallelAdd.nonNegativeInt("parallelAdd"), UpgradeRatio.fromNumbers(speedNumerator, speedDenominator),
                UpgradeRatio.fromNumbers(energyNumerator, energyDenominator),
                UpgradeRatio.fromNumbers(fluidNumerator, fluidDenominator), recipeModifiers, fixedModifiers);
    }

    public UpgradeEntry(ResourceLocation id, Object parallelAdd, UpgradeRatio speed, UpgradeRatio energy, UpgradeRatio fluid, List<RecipeModifier> recipeModifiers, List<UpgradeModifierRule> fixedModifiers) {
        this(id, ExactIntegers.intValueExact(parallelAdd, "parallelAdd", 0), speed, energy, fluid, recipeModifiers,
                fixedModifiers);
    }

    @HideFromJS
    public UpgradeEntry {
        Objects.requireNonNull(id, "id");
        recipeModifiers = ModifierSequence.freeze(recipeModifiers);
        fixedModifiers = List.copyOf(fixedModifiers);
        new RecipeModifiers(recipeModifiers);
        Objects.requireNonNull(speed);
        Objects.requireNonNull(energy);
        Objects.requireNonNull(fluid);
        if (parallelAdd < 0 || !speed.hasSource() || !energy.hasSource() || !fluid.hasSource()) {
            throw new IllegalArgumentException("Invalid factory upgrade entry");
        }
    }

    public UpgradeEntry multipliedBy(Object countValue) {
        int count = ExactIntegers.intValueExact(countValue, "Upgrade stack count", 1);
        int parallel = Math.multiplyExact(parallelAdd, count);
        var rules = ModifierSequence.repeat(recipeModifiers, count);

        return new UpgradeEntry(
                id,
                parallel,
                speed.power(count),
                energy.power(count),
                fluid.power(count),
                rules,
                fixedModifiers.stream().map(rule -> rule.multipliedBy(count)).toList());
    }

    public int speedNumerator() {
        return speed.numerator();
    }

    public int speedDenominator() {
        return speed.denominator();
    }

    public int energyNumerator() {
        return energy.numerator();
    }

    public int energyDenominator() {
        return energy.denominator();
    }

    public int fluidNumerator() {
        return fluid.numerator();
    }

    public int fluidDenominator() {
        return fluid.denominator();
    }

    public UpgradeEntry withRecipeModifiers(List<RecipeModifier> rules) {
        return new UpgradeEntry(id, parallelAdd, speed, energy, fluid, rules, fixedModifiers);
    }

    public UpgradeEntry withFixedModifiers(List<UpgradeModifierRule> rules) {
        return new UpgradeEntry(id, parallelAdd, speed, energy, fluid, recipeModifiers, rules);
    }

    public UpgradeSnapshot snapshot(long revision) {
        return new UpgradeSnapshot(
                revision,
                Math.addExact(1, parallelAdd),
                speed,
                energy,
                fluid,
                recipeModifiers,
                fixedModifiers);
    }
}
