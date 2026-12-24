package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.ItemStackSnapshots;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.util.callback.ServerCallbackRegistry;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Internal item preparation, callback generations and reentry guard; no
 * callback is saved with a paid run.
 */
public final class RecipeItemCallbackService {

    private static long epoch;
    private static long scriptGeneration = -1;
    private static boolean preparing;
    private static final ServerCallbackRegistry<RecipeItemCallbacks.Checker> CHECKERS = new ServerCallbackRegistry<>(
            RecipeItemCallbackService::changed);
    private static final ServerCallbackRegistry<RecipeItemCallbacks.Modifier> MODIFIERS = new ServerCallbackRegistry<>(
            RecipeItemCallbackService::changed);
    private static final ServerCallbackRegistry<RecipeItemCallbacks.InputModifier> INPUT_MODIFIERS = new ServerCallbackRegistry<>(
            RecipeItemCallbackService::changed);
    private static Map<ResourceLocation, RecipeItemCallbacks.Checker> scriptCheckers = Map.of();
    private static Map<ResourceLocation, RecipeItemCallbacks.Modifier> scriptModifiers = Map.of();
    private static Map<ResourceLocation, RecipeItemCallbacks.InputModifier> scriptInputModifiers = Map.of();
    private static final Set<String> reported = new HashSet<>();

    public record Prepared(MachineRecipe definition, long epoch) {}

    /** Owner-budgeted input transformation over one frozen declaration. */
    public static final class InputPreparation {

        private final MachineRecipe source;
        private final List<ItemAmount> inputs;
        private final RecipeItemCallbacks.Context base;
        private final HolderLookup.Provider registries;
        private final List<RecipeScriptOptions.ItemCallbacks> bindings;
        private final long capturedEpoch;
        private int rowCursor, modifierCursor, workUsed;
        private ItemStack item;
        private long amount;
        private boolean rejected, complete;
        private MachineRecipe definition;

        private InputPreparation(MachineRecipe source, RecipeItemCallbacks.Context base, HolderLookup.Provider registries) {
            this.source = source;
            this.base = base;
            this.registries = registries;
            capturedEpoch = epoch;
            bindings = source.scriptOptions().itemCallbacks().stream()
                    .filter(binding -> binding.io() == RecipeModifier.Io.INPUT && !binding.modifiers().isEmpty()).toList();
            inputs = bindings.isEmpty() ? source.inputs() : new ArrayList<>(source.inputs());
            if (bindings.isEmpty()) {
                definition = source;
            }
        }

        public int workUsed() {
            return workUsed;
        }

        public boolean rejected() {
            return rejected;
        }

        public Optional<Prepared> prepared() {
            return complete && !rejected && capturedEpoch == epoch ? Optional
                    .of(new Prepared(definition, capturedEpoch)) : Optional.empty();
        }

        public void advance(int budget) {
            ServerCallbackRegistry.requireServer();
            workUsed = 0;
            if (budget < 0) {
                throw new IllegalArgumentException("Negative input preparation budget");
            }
            if (rejected || complete || budget == 0) {
                return;
            }
            if (capturedEpoch != epoch || RecipeLifecyclePublisher.isDispatching()) {
                rejected = true;
                return;
            }
            if (definition != null) {
                workUsed = 1;
                complete = true;
                return;
            }
            ResourceLocation activeHandler = null;
            preparing = true;
            try {
                while (rowCursor < bindings.size() && workUsed < budget) {
                    var binding = bindings.get(rowCursor);
                    var row = inputs.get(binding.row());
                    if (item == null) {
                        amount = row.amount();
                        row.allocation().effective(true);
                        if (row.matcher().isPresent() && !(row.matcher().orElseThrow() instanceof ItemInputMatcher.Exact)) {
                            throw new IllegalArgumentException("Input modifiers require a selected exact item");
                        }
                        item = row.ingredientStack();
                    }
                    if (modifierCursor < binding.modifiers().size()) {
                        activeHandler = binding.modifiers().get(modifierCursor++);
                        workUsed++;
                        var context = base.withRow(RecipeModifier.Io.INPUT, binding.row(), amount);
                        var exact = inputModifier(activeHandler);
                        if (exact != null) {
                            var proposal = Objects.requireNonNull(
                                    exact.modify(context, ItemStackSnapshots.detached(item, registries)),
                                    "Input requirement proposal");
                            item = ItemStackSnapshots.detached(proposal.stack(), registries);
                            amount = proposal.amount();
                        } else {
                            var legacy = modifier(activeHandler);
                            if (legacy == null) {
                                throw new IllegalArgumentException("Unknown input item modifier: " + activeHandler);
                            }
                            if (amount > Integer.MAX_VALUE) {
                                throw new IllegalArgumentException(
                                        "Input modifiers with long requirements need an InputModifier result");
                            }
                            var proposal = Objects.requireNonNull(
                                    legacy.modify(context, ItemStackSnapshots.detached(item, registries).copyWithCount((int) amount)),
                                    "Input item modifier result");
                            if (proposal.isEmpty() || proposal.getCount() < 1) {
                                throw new IllegalArgumentException("Input item modifiers must return a positive demand");
                            }
                            amount = proposal.getCount();
                            item = ItemStackSnapshots.detached(proposal.copyWithCount(1), registries);
                        }
                        continue;
                    }
                    workUsed++;
                    inputs.set(
                            binding.row(),
                            new ItemAmount(
                                    item,
                                    amount,
                                    row.chance(),
                                    row.selector(),
                                    row.match(),
                                    row.previewStack(),
                                    row.parallelUnaffected(),
                                    0,
                                    0,
                                    false).withAllocation(row.allocation()).capture(registries));
                    rowCursor++;
                    modifierCursor = 0;
                    item = null;
                }
                if (rowCursor == bindings.size() && workUsed < budget) {
                    workUsed++;
                    var retained = new ArrayList<RecipeScriptOptions.ItemCallbacks>();
                    for (var binding : source.scriptOptions().itemCallbacks()) {
                        if (binding.io() == RecipeModifier.Io.OUTPUT) {
                            retained.add(binding);
                        } else if (binding.checker().isPresent()) {
                            retained.add(
                                    new RecipeScriptOptions.ItemCallbacks(binding.io(), binding.row(), binding.checker(), List.of()));
                        }
                    }
                    definition = source
                            .withPreparedInputs(inputs, source.fluidInputRequirements(), source.chemicals().inputs(), retained);
                    complete = capturedEpoch == epoch;
                    rejected = !complete;
                }
            } catch (RuntimeException invalid) {
                report(activeHandler, base, invalid);
                rejected = true;
            } finally {
                preparing = false;
            }
        }
    }

    public static InputPreparation beginInputs(MachineRecipe source, RecipeItemCallbacks.Context context, HolderLookup.Provider registries) {
        ServerCallbackRegistry.requireServer();
        return new InputPreparation(source, context, registries);
    }

    public static RecipeCandidate<ItemResourceKey> compilePrepared(MachineRecipe definition, ResourceLocation id, HolderLookup.Provider registries) {
        return definition.compile(id, registries);
    }

    /**
     * The caller supplies every physically selected input slice, including
     * nondeducted catalysts.
     */
    public record InputItem(int row, ItemStack item, long amount) {

        public InputItem {
            Objects.requireNonNull(item, "item");
            if (row < 0 || item.isEmpty() || amount < 1) {
                throw new IllegalArgumentException("Invalid item callback input slice");
            }
        }
    }

    private RecipeItemCallbackService() {}

    private static void changed() {
        if (preparing) {
            throw new IllegalStateException("Item callbacks cannot change their registry while preparing a recipe");
        }
        epoch = Math.incrementExact(epoch);
        reported.clear();
    }

    public static boolean isPreparing() {
        return preparing;
    }

    public static long epoch() {
        return epoch;
    }

    public static boolean isCurrent(long expectedEpoch) {
        return epoch == expectedEpoch;
    }

    public static void registerChecker(ResourceLocation id, RecipeItemCallbacks.Checker checker) {
        CHECKERS.register(id, checker);
    }

    public static void registerModifier(ResourceLocation id, RecipeItemCallbacks.Modifier modifier) {
        MODIFIERS.register(id, modifier);
    }

    public static void registerInputModifier(ResourceLocation id, RecipeItemCallbacks.InputModifier modifier) {
        INPUT_MODIFIERS.register(id, modifier);
    }

    public static void removeChecker(ResourceLocation id) {
        CHECKERS.remove(id);
    }

    public static void removeModifier(ResourceLocation id) {
        MODIFIERS.remove(id);
    }

    public static void removeInputModifier(ResourceLocation id) {
        INPUT_MODIFIERS.remove(id);
    }

    public static void invalidateChecker(ResourceLocation id) {
        CHECKERS.invalidate(id);
    }

    public static void invalidateModifier(ResourceLocation id) {
        MODIFIERS.invalidate(id);
    }

    public static void invalidateInputModifier(ResourceLocation id) {
        INPUT_MODIFIERS.invalidate(id);
    }

    /**
     * One sealed KubeJS generation; Java host handlers retain precedence over equal
     * script IDs.
     */
    public static void installScriptCallbacks(long generation, Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers, Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers) {
        installScriptCallbacks(generation, checkers, modifiers, Map.of());
    }

    public static void installScriptCallbacks(long generation, Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers, Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers, Map<ResourceLocation, RecipeItemCallbacks.InputModifier> inputModifiers) {
        ServerCallbackRegistry.requireServer();
        if (generation < scriptGeneration) {
            return;
        }
        var nextCheckers = Map.copyOf(checkers);
        var nextModifiers = Map.copyOf(modifiers);
        var nextInputModifiers = Map.copyOf(inputModifiers);
        for (var id : nextCheckers.keySet()) {
            requireScriptId(id);
        }
        for (var id : nextModifiers.keySet()) {
            requireScriptId(id);
        }
        for (var id : nextInputModifiers.keySet()) {
            requireScriptId(id);
        }
        if (generation != scriptGeneration || !nextCheckers.equals(scriptCheckers) || !nextModifiers.equals(scriptModifiers) || !nextInputModifiers.equals(scriptInputModifiers)) {
            changed();
            scriptGeneration = generation;
            scriptCheckers = nextCheckers;
            scriptModifiers = nextModifiers;
            scriptInputModifiers = nextInputModifiers;
        }
    }

    private static void requireScriptId(ResourceLocation id) {
        if (!id.getNamespace().equals("kubejs") || id.toString().length() > 256) {
            throw new IllegalArgumentException("KubeJS item callbacks require bounded kubejs IDs");
        }
    }

    /**
     * Converts required inputs before any planner sees the candidate; inventories
     * remain untouched.
     */
    public static Optional<Prepared> prepareInputs(MachineRecipe original, RecipeItemCallbacks.Context base, HolderLookup.Provider registries) {
        var preparation = beginInputs(original, base, registries);
        preparation.advance(Integer.MAX_VALUE);
        return preparation.prepared();
    }

    record PreparedOutputs(List<ItemAmount> rows, long epoch) {}

    static Optional<PreparedOutputs> prepareOutputs(ItemRecipeData original, RecipeScriptOptions options, RecipeItemCallbacks.Context base, HolderLookup.Provider registries) {
        ServerCallbackRegistry.requireServer();
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(registries, "registries");
        if (RecipeLifecyclePublisher.isDispatching()) {
            return Optional.empty();
        }
        long capturedEpoch = epoch;
        var result = new ArrayList<>(original.outputs());
        ResourceLocation activeHandler = null;
        try {
            options.validateRows(original.inputs().size(), result.size());
            // Even input-only checks must be resolvable before output preparation can
            // produce a candidate with a frozen callback generation.
            for (var binding : options.itemCallbacks()) {
                if (binding.checker().isPresent() && checker(binding.checker().orElseThrow()) == null) {
                    return Optional.empty();
                }
                for (var id : binding.modifiers()) {
                    if (modifier(id) == null && (binding.io() != RecipeModifier.Io.INPUT || inputModifier(id) == null)) {
                        return Optional.empty();
                    }
                }
            }
            preparing = true;
            for (var binding : options.itemCallbacks()) {
                if (binding.io() != RecipeModifier.Io.OUTPUT) {
                    continue;
                }
                var row = result.get(binding.row());
                var context = base.withRow(RecipeModifier.Io.OUTPUT, binding.row(), row.amount());
                var item = row.ingredientStack();
                for (var id : binding.modifiers()) {
                    activeHandler = id;
                    var proposal = Objects.requireNonNull(
                            modifier(id).modify(context, ItemStackSnapshots.detached(item, registries)),
                            "Item modifier result");
                    if (proposal.isEmpty() || proposal.getCount() != 1) {
                        throw new IllegalArgumentException(
                                "Item modifiers must return one nonempty prototype; the original long amount is preserved");
                    }
                    item = ItemStackSnapshots.detached(proposal, registries);
                }
                result.set(
                        binding.row(),
                        new ItemAmount(
                                item,
                                row.amount(),
                                row.chance(),
                                row.selector(),
                                "exact",
                                row.previewStack(),
                                row.parallelUnaffected(),
                                row.minAmount(),
                                row.maxAmount(),
                                row.ignoreOutputCheck()).capture(registries));
            }
            MachineRecipe.validateAmounts(result);
            return capturedEpoch == epoch ? Optional.of(new PreparedOutputs(List.copyOf(result), capturedEpoch)) : Optional
                    .empty();
        } catch (RuntimeException invalid) {
            report(activeHandler, base, invalid);

            return Optional.empty();
        } finally {
            preparing = false;
        }
    }

    public enum InputCheck {
        ALLOWED,
        REJECTED,
        STALE,
        ERROR
    }

    public static InputCheck checkInputs(RecipeScriptOptions options, RecipeItemCallbacks.Context base, List<InputItem> inputs, HolderLookup.Provider registries, long expectedEpoch) {
        ServerCallbackRegistry.requireServer();
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(inputs, "inputs");
        Objects.requireNonNull(registries, "registries");
        if (expectedEpoch != epoch || RecipeLifecyclePublisher.isDispatching()) {
            return InputCheck.STALE;
        }
        ResourceLocation activeHandler = null;
        try {
            preparing = true;
            for (var binding : options.itemCallbacks()) {
                if (binding.io() != RecipeModifier.Io.INPUT || binding.checker().isEmpty()) {
                    continue;
                }
                activeHandler = binding.checker().orElseThrow();
                var handler = checker(activeHandler);
                if (handler == null) {
                    return InputCheck.ERROR;
                }
                boolean selected = false;
                for (var slice : inputs) {
                    if (slice.row() != binding.row()) {
                        continue;
                    }
                    selected = true;
                    var context = base.withRow(RecipeModifier.Io.INPUT, binding.row(), slice.amount());
                    if (!handler.check(context, ItemStackSnapshots.detached(slice.item(), registries))) {
                        return epoch == expectedEpoch ? InputCheck.REJECTED : InputCheck.STALE;
                    }
                }
                if (!selected) {
                    return InputCheck.STALE;
                }
            }

            return epoch == expectedEpoch ? InputCheck.ALLOWED : InputCheck.STALE;
        } catch (RuntimeException invalid) {
            report(activeHandler, base, invalid);

            return epoch == expectedEpoch ? InputCheck.ERROR : InputCheck.STALE;
        } finally {
            preparing = false;
        }
    }

    private static RecipeItemCallbacks.Checker checker(ResourceLocation id) {
        var host = CHECKERS.find(id);

        return host == null ? scriptCheckers.get(id) : host;
    }

    private static RecipeItemCallbacks.Modifier modifier(ResourceLocation id) {
        var host = MODIFIERS.find(id);

        return host == null ? scriptModifiers.get(id) : host;
    }

    private static RecipeItemCallbacks.InputModifier inputModifier(ResourceLocation id) {
        var host = INPUT_MODIFIERS.find(id);
        return host == null ? scriptInputModifiers.get(id) : host;
    }

    private static void report(ResourceLocation id, RecipeItemCallbacks.Context context, RuntimeException invalid) {
        String key = id == null ? "declaration" : id.toString();
        if (reported.add(key)) {
            ModularMachine.LOGGER.warn(
                    "Recipe item callback {} rejected preparation for {} at {}",
                    key,
                    context.recipe(),
                    context.controllerPosition(),
                    invalid);
        }
    }

    public static void clear() {
        CHECKERS.clear();
        MODIFIERS.clear();
        INPUT_MODIFIERS.clear();
        scriptCheckers = Map.of();
        scriptModifiers = Map.of();
        scriptInputModifiers = Map.of();
        reported.clear();
        scriptGeneration = -1;
        epoch = 0;
        preparing = false;
    }
}
