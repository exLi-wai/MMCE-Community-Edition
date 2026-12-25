package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipe;

import net.minecraft.core.HolderLookup;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Detached native fixed-input/output declaration; every row shares its caller's
 * work.
 */
final class PatternNativeDeclarationProof {

    private enum Stage {
        SUPPORT,
        CALLBACKS,
        ITEM_INPUTS,
        ITEM_OUTPUTS,
        FLUID_INPUTS,
        FLUID_OUTPUTS,
        FLUID_TICK_INPUTS,
        CHEMICAL_INPUTS,
        CHEMICAL_OUTPUTS,
        CHEMICAL_TICK_INPUTS,
        COMPLETE
    }

    private final boolean outputsOnly;
    private final MachineRecipe recipe;
    private final UpgradeSnapshot upgrades;
    private final HolderLookup.Provider registries;
    private final Map<String, Map<PatternResourceKey, Long>> inputs = new HashMap<>();
    private final Map<PatternResourceKey, Long> outputs = new HashMap<>();
    private Stage stage = Stage.SUPPORT;
    private int row;
    private PatternRecipeDefinition.ExecutionCosts costs;
    private boolean supported = true;

    PatternNativeDeclarationProof(MachineRecipe recipe, UpgradeSnapshot upgrades, HolderLookup.Provider registries) {
        outputsOnly = false;
        this.recipe = Objects.requireNonNull(recipe, "recipe");
        this.upgrades = Objects.requireNonNull(upgrades, "upgrades");
        this.registries = Objects.requireNonNull(registries, "registries");
    }

    private PatternNativeDeclarationProof(MachineRecipe recipe, HolderLookup.Provider registries) {
        outputsOnly = true;
        this.recipe = recipe;
        this.registries = registries;
        upgrades = null;
    }

    /**
     * The catalog uses exactly the same output rows and overflow rules as
     * production.
     */
    static Map<PatternResourceKey, Long> fixedOutputs(MachineRecipe recipe, HolderLookup.Provider registries) {
        var declaration = new PatternNativeDeclarationProof(recipe, registries);
        try {
            declaration.advance(Integer.MAX_VALUE);
            return declaration.supported() ? declaration.outputs() : null;
        } catch (RuntimeException unavailable) {
            // A component codec may not support the pattern representation. Leave
            // this rank to the original matcher, without rejecting the native catalog.
            return null;
        }
    }

    int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative native pattern declaration budget");
        }
        int used = 0;
        while (!complete() && used < budget) {
            used++;
            try {
                advanceOne();
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                reject();
            }
        }

        return used;
    }

    boolean complete() {
        return stage == Stage.COMPLETE;
    }

    boolean supported() {
        return complete() && supported;
    }

    Map<PatternResourceKey, Long> inputs(String selector) {
        requireSupported();

        return Collections.unmodifiableMap(inputs.getOrDefault(selector, Map.of()));
    }

    Map<PatternResourceKey, Long> outputs() {
        requireSupported();

        return Collections.unmodifiableMap(outputs);
    }

    private void requireSupported() {
        if (!supported()) {
            throw new IllegalStateException("Native pattern declaration is incomplete or unsupported");
        }
    }

    private void advanceOne() {
        switch (stage) {
            case SUPPORT -> {
                if (!recipe.itemPayments().isEmpty() || !recipe.triggeredResources().isEmpty() || !recipe.ingredientArrays().randomOutputs().isEmpty() || !recipe.fluidPerTickOutputs().isEmpty() || !recipe.chemicals().perTickOutputs().isEmpty()) {
                    reject();
                } else {
                    if (!outputsOnly) {
                        costs = PatternRecipeDefinition.executionCosts(recipe.duration(), upgrades);
                    }
                    next(Stage.CALLBACKS);
                }
            }
            case CALLBACKS -> {
                if (row == recipe.scriptOptions().itemCallbacks().size()) {
                    next(outputsOnly ? Stage.ITEM_OUTPUTS : Stage.ITEM_INPUTS);
                } else if (!recipe.scriptOptions().itemCallbacks().get(row++).modifiers().isEmpty()) {
                    reject();
                }
            }
            case ITEM_INPUTS -> {
                if (row == recipe.inputs().size()) {
                    next(Stage.ITEM_OUTPUTS);
                    return;
                }
                var item = recipe.inputs().get(row++);
                if (item.chance() != 1 || item.minimumAmount() != item.amount() || item.ignoresComponents()) {
                    reject();
                } else if (item.matcher().isEmpty()) {
                    add(input(item.selector()), new NetworkHatchResource.Item(item.prototype(registries)), item.amount());
                }
            }
            case ITEM_OUTPUTS -> {
                if (row == recipe.outputs().size()) {
                    next(outputsOnly ? Stage.FLUID_OUTPUTS : Stage.FLUID_INPUTS);
                    return;
                }
                var item = recipe.outputs().get(row++);
                if (item.chance() != 1 || item.minimumAmount() != item.amount() || item.matcher().isPresent() || item.ignoreOutputCheck() || item.ignoresComponents()) {
                    reject();
                } else {
                    add(outputs, new NetworkHatchResource.Item(item.prototype(registries)), item.amount());
                }
            }
            case FLUID_INPUTS -> {
                if (row == recipe.fluidInputRequirements().size()) {
                    next(Stage.FLUID_OUTPUTS);
                    return;
                }
                var requirement = recipe.fluidInputRequirements().get(row++);
                if (requirement.chance() != 1) {
                    reject();
                } else {
                    var fluid = requirement.stack();
                    add(
                            input(requirement.selector(recipe.selectors().fluidInput())),
                            new NetworkHatchResource.Fluid(fluid),
                            fluid.getAmount());
                }
            }
            case FLUID_OUTPUTS -> {
                if (row == recipe.fluidOutputRequirements().size()) {
                    next(outputsOnly ? Stage.CHEMICAL_OUTPUTS : Stage.FLUID_TICK_INPUTS);
                    return;
                }
                var requirement = recipe.fluidOutputRequirements().get(row++);
                if (requirement.chance() != 1 || requirement.ignoreOutputCheck()) {
                    reject();
                } else {
                    var fluid = requirement.stack();
                    add(outputs, new NetworkHatchResource.Fluid(fluid), fluid.getAmount());
                }
            }
            case FLUID_TICK_INPUTS -> {
                if (row == recipe.fluidPerTickInputs().size()) {
                    next(Stage.CHEMICAL_INPUTS);
                    return;
                }
                var requirement = recipe.fluidPerTickInputs().get(row++);
                if (requirement.chance() != 1) {
                    reject();
                } else {
                    var fluid = requirement.stack();
                    add(
                            input(requirement.selector(recipe.selectors().fluidPerTick())),
                            new NetworkHatchResource.Fluid(fluid),
                            costs.totalFluidInput(fluid.getAmount()));
                }
            }
            case CHEMICAL_INPUTS -> {
                if (row == recipe.chemicals().inputs().size()) {
                    next(Stage.CHEMICAL_OUTPUTS);
                    return;
                }
                var chemical = recipe.chemicals().inputs().get(row++);
                if (chemical.chance() != 1) {
                    reject();
                } else {
                    add(input(chemical.selector()), new NetworkHatchResource.Chemical(chemical.chemical()), chemical.amount());
                }
            }
            case CHEMICAL_OUTPUTS -> {
                if (row == recipe.chemicals().outputs().size()) {
                    next(outputsOnly ? Stage.COMPLETE : Stage.CHEMICAL_TICK_INPUTS);
                    return;
                }
                var chemical = recipe.chemicals().outputs().get(row++);
                if (chemical.chance() != 1 || chemical.ignoreOutputCheck()) {
                    reject();
                } else {
                    add(outputs, new NetworkHatchResource.Chemical(chemical.chemical()), chemical.amount());
                }
            }
            case CHEMICAL_TICK_INPUTS -> {
                if (row == recipe.chemicals().perTick().size()) {
                    next(Stage.COMPLETE);
                    return;
                }
                var chemical = recipe.chemicals().perTick().get(row++);
                if (chemical.chance() != 1) {
                    reject();
                } else {
                    add(
                            input(chemical.selector()),
                            new NetworkHatchResource.Chemical(chemical.chemical()),
                            costs.totalPerTick(chemical.amount()));
                }
            }
            case COMPLETE -> {}
        }
    }

    private Map<PatternResourceKey, Long> input(String selector) {
        return inputs.computeIfAbsent(selector, ignored -> new HashMap<>());
    }

    private void add(Map<PatternResourceKey, Long> target, NetworkHatchResource resource, long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Nonpositive native pattern quantity");
        }
        target.merge(PatternResourceKey.capture(resource, registries), amount, Math::addExact);
    }

    private void next(Stage next) {
        stage = next;
        row = 0;
    }

    private void reject() {
        supported = false;
        stage = Stage.COMPLETE;
    }
}
