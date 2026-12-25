package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.routing.RecipeHatchKinds;

import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Internal component availability; quantities and transactions remain separate.
 */
public final class RecipeResourceRequirements {

    private static final Map<HatchKind, MissingReason> MISSING_REASONS = Map.of(
            HatchKind.ITEM_INPUT,
            new MissingReason(RecipeRunStatus.MISSING_ITEM_INPUT, FactoryThreadState.Reason.MISSING_ITEM_INPUT),
            HatchKind.ITEM_OUTPUT,
            new MissingReason(RecipeRunStatus.MISSING_ITEM_OUTPUT, FactoryThreadState.Reason.MISSING_ITEM_OUTPUT),
            HatchKind.ENERGY_INPUT,
            new MissingReason(RecipeRunStatus.MISSING_ENERGY_INPUT, FactoryThreadState.Reason.MISSING_ENERGY_INPUT),
            HatchKind.ENERGY_OUTPUT,
            new MissingReason(RecipeRunStatus.MISSING_ENERGY_OUTPUT, FactoryThreadState.Reason.MISSING_ENERGY_OUTPUT),
            HatchKind.FLUID_INPUT,
            new MissingReason(RecipeRunStatus.MISSING_FLUID_INPUT, FactoryThreadState.Reason.MISSING_FLUID_INPUT),
            HatchKind.FLUID_OUTPUT,
            new MissingReason(RecipeRunStatus.MISSING_FLUID_OUTPUT, FactoryThreadState.Reason.MISSING_FLUID_OUTPUT),
            HatchKind.CHEMICAL_INPUT,
            new MissingReason(RecipeRunStatus.MISSING_CHEMICAL_INPUT, FactoryThreadState.Reason.MISSING_CHEMICAL_INPUT),
            HatchKind.CHEMICAL_OUTPUT,
            new MissingReason(RecipeRunStatus.MISSING_CHEMICAL_OUTPUT, FactoryThreadState.Reason.MISSING_CHEMICAL_OUTPUT));

    private final Map<HatchKind, Set<String>> selectors = new EnumMap<>(HatchKind.class);

    private RecipeResourceRequirements(RecipeExecutionTicket ticket) {
        ticket.requireServerThread();
        for (var hatch : ticket.hatches()) {
            selectors.computeIfAbsent(hatch.kind(), ignored -> new HashSet<>()).add(hatch.selector());
        }
    }

    public static RecipeResourceRequirements capture(RecipeExecutionTicket ticket) {
        return new RecipeResourceRequirements(ticket);
    }

    public static Optional<HatchKind> missing(RecipeExecutionTicket ticket, MachineRecipe recipe) {
        return capture(ticket).missing(recipe);
    }

    public static boolean has(RecipeExecutionTicket ticket, HatchKind kind, String selector) {
        ticket.requireServerThread();
        return ticket.hatches().stream().anyMatch(hatch -> hatch.kind() == kind && hatch.selector().equals(selector));
    }

    public Optional<HatchKind> missing(MachineRecipe recipe) {
        for (var hatch : recipe.requiredHatches()) {
            if (!has(hatch.kind(), hatch.selector())) {
                return Optional.of(hatch.kind());
            }
        }
        return Optional.empty();
    }

    public record RequiredHatch(HatchKind kind, String selector) {}

    static Set<RequiredHatch> forCandidate(RecipeCatalog catalog, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition) {
        return forCandidate(catalog, candidate, definition, Set.of());
    }

    static Set<RequiredHatch> forCandidate(RecipeCatalog catalog, RecipeCandidate<ItemResourceKey> candidate, MachineRecipe definition, Collection<RequiredHatch> extensionHatches) {
        var hatches = new HashSet<RequiredHatch>();
        if (definition != null) {
            hatches.addAll(definition.requiredHatches());
            hatches.addAll(extensionHatches);
            return Set.copyOf(hatches);
        }
        String id = candidate.id();
        for (var row : catalog.fluidInputRequirements(id)) {
            hatches.add(new RequiredHatch(HatchKind.FLUID_INPUT, row.selector(catalog.selectors(id).fluidInput())));
        }
        for (var row : catalog.guaranteedFluidOutputs(id)) {
            hatches.add(new RequiredHatch(HatchKind.FLUID_OUTPUT, row.selector(catalog.selectors(id).fluidOutput())));
        }
        candidate.inputs().forEach(input -> hatches.add(new RequiredHatch(HatchKind.ITEM_INPUT, input.key().selector())));
        candidate.outputs().stream().filter(output -> !output.ignoreOutputCheck())
                .forEach(output -> hatches.add(new RequiredHatch(HatchKind.ITEM_OUTPUT, output.key().selector())));
        hatches.addAll(extensionHatches);
        return Set.copyOf(hatches);
    }

    /**
     * Compile once, preserving declaration order for the first missing-hatch
     * diagnosis.
     */
    public static List<RequiredHatch> declared(MachineRecipe recipe) {
        var hatches = new LinkedHashSet<RequiredHatch>();
        for (var group : recipe.ingredientArrays().randomOutputs()) {
            hatches.add(new RequiredHatch(HatchKind.ITEM_OUTPUT, group.selector()));
        }
        for (var row : recipe.triggeredResources().rows()) {
            var kind = RecipeTriggeredResources.kind(row);
            hatches.add(new RequiredHatch(kind, row.selector()));
        }
        for (var group : recipe.ingredientArrays().inputs()) {
            if (group.optional()) {
                continue;
            }
            var kind = RecipeHatchKinds.ingredientInput(group.resource());
            hatches.add(new RequiredHatch(kind, group.selector()));
        }
        // Chance controls consumption or production, not declared hatch requirements.
        // Zero-chance inputs still need catalysts; outputs retain frozen item hatches.
        for (var input : recipe.inputs()) {
            hatches.add(new RequiredHatch(HatchKind.ITEM_INPUT, input.selector()));
        }
        for (var output : recipe.outputs()) {
            if (!output.ignoreOutputCheck()) {
                hatches.add(new RequiredHatch(HatchKind.ITEM_OUTPUT, output.selector()));
            }
        }
        for (var input : recipe.fluidInputRequirements()) {
            hatches.add(new RequiredHatch(HatchKind.FLUID_INPUT, input.selector(recipe.selectors().fluidInput())));
        }
        for (var output : recipe.fluidOutputRequirements()) {
            if (!output.ignoreOutputCheck()) {
                hatches.add(new RequiredHatch(HatchKind.FLUID_OUTPUT, output.selector(recipe.selectors().fluidOutput())));
            }
        }
        if (recipe.energyPerTick() > 0) {
            hatches.add(new RequiredHatch(HatchKind.ENERGY_INPUT, recipe.selectors().energyInput()));
        }
        if (recipe.energyOutputPerTick() > 0) {
            hatches.add(new RequiredHatch(HatchKind.ENERGY_OUTPUT, recipe.selectors().energyOutput()));
        }
        for (var input : recipe.fluidPerTickInputs()) {
            hatches.add(new RequiredHatch(HatchKind.FLUID_INPUT, input.selector(recipe.selectors().fluidPerTick())));
        }
        for (var output : recipe.fluidPerTickOutputs()) {
            hatches.add(new RequiredHatch(HatchKind.FLUID_OUTPUT, output.selector()));
        }
        for (var input : recipe.chemicals().inputs()) {
            hatches.add(new RequiredHatch(HatchKind.CHEMICAL_INPUT, input.selector()));
        }
        for (var input : recipe.chemicals().perTick()) {
            hatches.add(new RequiredHatch(HatchKind.CHEMICAL_INPUT, input.selector()));
        }
        for (var output : recipe.chemicals().outputs()) {
            if (!output.ignoreOutputCheck()) {
                hatches.add(new RequiredHatch(HatchKind.CHEMICAL_OUTPUT, output.selector()));
            }
        }
        for (var output : recipe.chemicals().perTickOutputs()) {
            hatches.add(new RequiredHatch(HatchKind.CHEMICAL_OUTPUT, output.selector()));
        }
        return List.copyOf(hatches);
    }

    private boolean has(HatchKind kind, String selector) {
        return selectors.getOrDefault(kind, Set.of()).contains(selector);
    }

    boolean containsAll(Collection<RequiredHatch> required) {
        for (var hatch : required) {
            if (!has(hatch.kind(), hatch.selector())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof RecipeResourceRequirements requirements && selectors.equals(requirements.selectors);
    }

    @Override
    public int hashCode() {
        return selectors.hashCode();
    }

    public static RecipeRunStatus ordinaryResult(HatchKind missing) {
        return missingReason(missing).ordinary();
    }

    public static FactoryThreadState.Reason factoryReason(HatchKind missing) {
        return missingReason(missing).factory();
    }

    private static MissingReason missingReason(HatchKind missing) {
        var reason = MISSING_REASONS.get(missing);
        if (reason == null) {
            throw new IllegalArgumentException("Unsupported missing recipe component: " + missing);
        }

        return reason;
    }

    private record MissingReason(RecipeRunStatus ordinary, FactoryThreadState.Reason factory) {}
}
