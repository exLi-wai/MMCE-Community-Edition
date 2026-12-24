package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.ModifierSequence;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Effective upgrade values shared by admission and freezing of new runs. */
public record UpgradeSnapshot(
                              long revision,
                              int parallelLimit,
                              UpgradeRatio speed,
                              UpgradeRatio energy,
                              UpgradeRatio fluid,
                              List<RecipeModifier> recipeModifiers,
                              List<UpgradeModifierRule> fixedModifiers) {

    public UpgradeSnapshot(long revision, int parallelLimit, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator, List<RecipeModifier> recipeModifiers, List<UpgradeModifierRule> fixedModifiers) {
        this(revision, parallelLimit, UpgradeRatio.of(speedNumerator, speedDenominator),
                UpgradeRatio.of(energyNumerator, energyDenominator), UpgradeRatio.of(fluidNumerator, fluidDenominator),
                recipeModifiers, fixedModifiers);
    }

    public UpgradeSnapshot(long revision, int parallelLimit, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator, List<RecipeModifier> recipeModifiers) {
        this(revision, parallelLimit, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
                fluidDenominator, recipeModifiers, List.of());
    }

    public UpgradeSnapshot(long revision, int parallelLimit, int speedNumerator, int speedDenominator, int energyNumerator, int energyDenominator, int fluidNumerator, int fluidDenominator) {
        this(revision, parallelLimit, speedNumerator, speedDenominator, energyNumerator, energyDenominator, fluidNumerator,
                fluidDenominator, List.of());
    }

    public UpgradeSnapshot {
        recipeModifiers = ModifierSequence.freeze(recipeModifiers);
        var keyed = new LinkedHashMap<String, UpgradeModifierRule>();
        for (var rule : fixedModifiers) {
            keyed.putIfAbsent(rule.modifierKey(), rule);
        }
        fixedModifiers = List.copyOf(keyed.values());
        new RecipeModifiers(effectiveModifiers(recipeModifiers, fixedModifiers));
        if (revision < 0 || parallelLimit < 1 || energy == null || fluid == null || speed == null || speed.hasSource() != energy.hasSource() || speed.hasSource() != fluid.hasSource()) {
            throw new IllegalArgumentException("Invalid factory upgrade snapshot");
        }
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

    // Publication equality is separate from the source identity used by
    // composition.
    @Override
    public boolean equals(Object other) {
        return other instanceof UpgradeSnapshot value && revision == value.revision && parallelLimit == value.parallelLimit && speed.publicationKey().equals(value.speed.publicationKey()) && energy.publicationKey().equals(value.energy.publicationKey()) && fluid.publicationKey().equals(value.fluid.publicationKey()) && recipeModifiers.equals(value.recipeModifiers) && fixedModifiers.equals(value.fixedModifiers);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                revision,
                parallelLimit,
                speed.publicationKey(),
                energy.publicationKey(),
                fluid.publicationKey(),
                recipeModifiers,
                fixedModifiers);
    }

    public static UpgradeSnapshot identity(long revision) {
        return new UpgradeSnapshot(revision, 1, 1, 1, 1, 1, 1, 1);
    }

    public UpgradeSnapshot withRevision(long revision) {
        return new UpgradeSnapshot(revision, parallelLimit, speed, energy, fluid, recipeModifiers, fixedModifiers);
    }

    /** Effective rules for new starts, after first-source key selection. */
    @Override
    public List<RecipeModifier> recipeModifiers() {
        return effectiveModifiers(recipeModifiers, fixedModifiers);
    }

    /**
     * Unkeyed rules retained separately so composing buses cannot apply keyed rules
     * twice.
     */
    public List<RecipeModifier> unkeyedRecipeModifiers() {
        return recipeModifiers;
    }

    private static List<RecipeModifier> effectiveModifiers(List<RecipeModifier> unkeyed, List<UpgradeModifierRule> keyed) {
        if (keyed.isEmpty()) {
            return unkeyed;
        }
        var result = new ModifierSequence.Builder();
        result.append(unkeyed);
        for (var rule : keyed) {
            result.append(ModifierSequence.repeat(List.of(rule.modifier()), rule.applications()));
        }
        return result.build();
    }

    public static UpgradeSnapshot compose(List<UpgradeSnapshot> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) {
            throw new IllegalArgumentException("No factory upgrades");
        }
        var product = new Composition();
        long revision = 0;
        for (var snapshot : snapshots) {
            if (snapshot == null) {
                throw new IllegalArgumentException("Null factory upgrade");
            }
            revision = Math.max(revision, snapshot.revision());
            product.add(
                    snapshot.parallelLimit - 1,
                    snapshot.speed,
                    snapshot.energy,
                    snapshot.fluid,
                    snapshot.recipeModifiers,
                    snapshot.fixedModifiers);
        }

        return product.finish(revision);
    }

    /** Combine all live slot contributions before truncating the final ratios. */
    public static UpgradeSnapshot fromEntries(Iterable<UpgradeEntry> entries, long revision) {
        var product = new Composition();
        for (var entry : entries) {
            product.add(
                    entry.parallelAdd(),
                    entry.speed(),
                    entry.energy(),
                    entry.fluid(),
                    entry.recipeModifiers(),
                    entry.fixedModifiers());
        }

        return product.finish(revision);
    }

    private static final class Composition {

        private int parallel = 1;
        private final UpgradeRatio.Product speed = new UpgradeRatio.Product();
        private final UpgradeRatio.Product energy = new UpgradeRatio.Product();
        private final UpgradeRatio.Product fluid = new UpgradeRatio.Product();
        private final ModifierSequence.Builder rules = new ModifierSequence.Builder();
        private final LinkedHashMap<String, UpgradeModifierRule> keyed = new LinkedHashMap<>();

        void add(int amount, UpgradeRatio speedFactor, UpgradeRatio energyFactor, UpgradeRatio fluidFactor, List<RecipeModifier> modifiers, List<UpgradeModifierRule> fixed) {
            parallel = Math.addExact(parallel, amount);
            speed.multiply(speedFactor);
            energy.multiply(energyFactor);
            fluid.multiply(fluidFactor);
            rules.append(modifiers);
            fixed.forEach(rule -> keyed.putIfAbsent(rule.modifierKey(), rule));
        }

        UpgradeSnapshot finish(long revision) {
            return new UpgradeSnapshot(
                    revision,
                    parallel,
                    speed.finish(),
                    energy.finish(),
                    fluid.finish(),
                    rules.build(),
                    List.copyOf(keyed.values()));
        }
    }

    public int durationFor(int baseDuration) {
        if (baseDuration <= 0) {
            throw new IllegalArgumentException("Invalid base duration");
        }
        return Math.toIntExact(speed.divideCeil(baseDuration));
    }

    /**
     * Integer view of the speed, saturated at the longest representable recipe
     * duration.
     */
    public int stepsPerTick() {
        return speed.exceeds(Integer.MAX_VALUE) ? Integer.MAX_VALUE : Math.toIntExact(speed.multiplyCeil(1));
    }

    public long energyPerTick(long base) {
        try {
            return energy.multiplyCeil(base);
        } catch (ArithmeticException overflow) {
            throw new ArithmeticException("Upgraded energy input per tick exceeds long range");
        }
    }

    public long fluidPerTick(long base) {
        try {
            return Math.toIntExact(fluid.multiplyCeil(base));
        } catch (ArithmeticException overflow) {
            throw new ArithmeticException("Upgraded fluid input per tick exceeds int range");
        }
    }
}
