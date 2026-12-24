package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.MachineRecipe;

import java.util.Objects;

/** Detached declaration bounds share the admission owner's remaining work. */
final class ParallelArithmeticPlanning implements AutoCloseable {

    private enum Stage {
        CHEMICAL,
        TRIGGER,
        RANDOM,
        SCALARS,
        FLUID_INPUTS,
        FLUID_OUTPUTS,
        FLUID_COMPLETION,
        ITEM_COMPLETION,
        COMPLETE
    }

    private MachineRecipe definition;
    private UpgradeSnapshot upgrades;
    private final boolean aggregate;
    private ChemicalTransactions.ArithmeticCursor chemicals;
    private RecipeTriggeredResources.ArithmeticCursor triggers;
    private RecipeRandomItemOutputs.ArithmeticCursor random;
    private Stage stage = Stage.CHEMICAL;
    private int maximum;
    private int rowIndex;
    private boolean closed;

    ParallelArithmeticPlanning(MachineRecipe definition, int limit, boolean aggregate, UpgradeSnapshot upgrades) {
        this.definition = Objects.requireNonNull(definition, "definition");
        this.upgrades = Objects.requireNonNull(upgrades, "upgrades");
        this.aggregate = aggregate;
        maximum = definition.parallelized() ? limit : Math.min(limit, 1);
    }

    boolean complete() {
        return !closed && stage == Stage.COMPLETE;
    }

    int maximum() {
        if (!complete()) {
            throw new IllegalStateException("Parallel arithmetic is incomplete or closed");
        }
        return maximum;
    }

    int advance(int budget) {
        if (closed) {
            throw new IllegalStateException("Parallel arithmetic is closed");
        }
        if (budget < 0) {
            throw new IllegalArgumentException("Negative parallel arithmetic budget");
        }
        int used = 0;
        try {
            while (!complete() && used < budget) {
                switch (stage) {
                    case CHEMICAL -> {
                        if (chemicals == null) {
                            chemicals = new ChemicalTransactions.ArithmeticCursor(definition, maximum, aggregate);
                        }
                        used += chemicals.advance(budget - used);
                        if (chemicals.complete()) {
                            maximum = chemicals.maximum();
                            chemicals.close();
                            chemicals = null;
                            stage = Stage.TRIGGER;
                        }
                    }
                    case TRIGGER -> {
                        if (triggers == null) {
                            triggers = new RecipeTriggeredResources.ArithmeticCursor(definition, maximum, aggregate, upgrades);
                        }
                        used += triggers.advance(budget - used);
                        if (triggers.complete()) {
                            maximum = triggers.maximum();
                            triggers.close();
                            triggers = null;
                            stage = Stage.RANDOM;
                        }
                    }
                    case RANDOM -> {
                        if (random == null) {
                            random = new RecipeRandomItemOutputs.ArithmeticCursor(definition, maximum, aggregate);
                        }
                        used += random.advance(budget - used);
                        if (random.complete()) {
                            maximum = random.maximum();
                            random.close();
                            random = null;
                            stage = Stage.SCALARS;
                        }
                    }
                    case SCALARS -> {
                        used++;
                        maximum = FrozenRecipeFactory
                                .energyTickLimit(maximum, definition.energyPerTick(), definition.energyOutputPerTick(), upgrades);
                        stage = aggregate ? Stage.FLUID_INPUTS : Stage.COMPLETE;
                    }
                    case FLUID_INPUTS -> {
                        used++;
                        if (rowIndex < definition.fluidPerTickInputs().size()) {
                            var row = definition.fluidPerTickInputs().get(rowIndex++);
                            maximum = FrozenRecipeFactory.aggregateFluidTickLimit(maximum, row.stack().getAmount(), upgrades);
                        } else {
                            rowIndex = 0;
                            stage = Stage.FLUID_OUTPUTS;
                        }
                    }
                    case FLUID_OUTPUTS -> {
                        used++;
                        if (rowIndex < definition.fluidPerTickOutputs().size()) {
                            var row = definition.fluidPerTickOutputs().get(rowIndex++);
                            maximum = Math.min(maximum, Integer.MAX_VALUE / row.stack().getAmount());
                        } else {
                            rowIndex = 0;
                            stage = Stage.FLUID_COMPLETION;
                        }
                    }
                    case FLUID_COMPLETION -> {
                        used++;
                        if (rowIndex < definition.fluidOutputRequirements().size()) {
                            var row = definition.fluidOutputRequirements().get(rowIndex++);
                            if (!row.parallelUnaffected()) {
                                maximum = Math.min(maximum, Integer.MAX_VALUE / row.stack().getAmount());
                            }
                        } else {
                            rowIndex = 0;
                            stage = Stage.ITEM_COMPLETION;
                        }
                    }
                    case ITEM_COMPLETION -> {
                        used++;
                        if (rowIndex < definition.outputs().size()) {
                            var row = definition.outputs().get(rowIndex++);
                            if (row.chance() > 0 && !row.parallelUnaffected()) {
                                maximum = (int) Math.min(maximum, Long.MAX_VALUE / row.amount());
                            }
                        } else {
                            stage = Stage.COMPLETE;
                        }
                    }
                    case COMPLETE -> throw new IllegalStateException("Completed parallel arithmetic");
                }
            }
            return used;
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (chemicals != null) {
            chemicals.close();
            chemicals = null;
        }
        if (triggers != null) {
            triggers.close();
            triggers = null;
        }
        if (random != null) {
            random.close();
            random = null;
        }
        definition = null;
        upgrades = null;
    }
}
