package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.StackIdentity;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** Internal weighted output selection captured once before the paid start. */
final class RecipeRandomItemOutputs {

    private static final long OUTPUT_SEED = 0x696E677265646965L;

    private RecipeRandomItemOutputs() {}

    record Choice<K>(K key, long minimum, long maximum, double weight) {

        Choice {
            Objects.requireNonNull(key, "key");
            if (minimum < 0 || maximum < minimum || maximum < 1 || !Double.isFinite(weight) || weight < 0 || weight > 1) {
                throw new IllegalArgumentException("Invalid weighted output quantity");
            }
        }
    }

    private interface ArithmeticGroupView<K> {

        List<Choice<K>> alternatives();

        double chance();

        boolean parallelUnaffected();
    }

    record Group<K>(List<Choice<K>> alternatives, double chance, boolean parallelUnaffected)
            implements
            ArithmeticGroupView<K> {

        Group {
            alternatives = List.copyOf(alternatives);
            if (alternatives.isEmpty() || !Double.isFinite(chance) || chance < 0 || chance > 1 || totalWeight(alternatives) <= 0) {
                throw new IllegalArgumentException(
                        "Random item outputs need candidates, a probability and positive total weight");
            }
        }
    }

    static int arithmeticLimit(MachineRecipe definition, int limit, boolean aggregate) {
        try (var cursor = new ArithmeticCursor(definition, limit, aggregate)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
            return cursor.maximum();
        }
    }

    /**
     * A group selects at most one candidate per attempt, including duplicate keys.
     */
    static <K> int arithmeticLimit(List<RecipeCandidate.Output<K>> outputs, List<Group<K>> groups, int limit, boolean aggregate) {
        try (var cursor = new ArithmeticPlanning<>(outputs, groups, limit, aggregate)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
            return cursor.maximum();
        }
    }

    /**
     * Captures source rows and choices before applying the shared arithmetic rules.
     */
    static final class ArithmeticCursor implements AutoCloseable {

        private MachineRecipe definition;
        private List<RecipeCandidate.Output<StackIdentity>> outputs = new ArrayList<>();
        private List<ArithmeticGroupView<StackIdentity>> groups = new ArrayList<>();
        private List<Choice<StackIdentity>> alternatives;
        private ArithmeticPlanning<StackIdentity> planning;
        private final int limit;
        private final boolean aggregate;
        private int outputIndex;
        private int groupIndex;
        private int choiceIndex;
        private boolean positiveWeight;
        private boolean closed;

        ArithmeticCursor(MachineRecipe definition, int limit, boolean aggregate) {
            this.definition = Objects.requireNonNull(definition, "definition");
            this.limit = limit;
            this.aggregate = aggregate;
        }

        boolean complete() {
            return !closed && planning != null && planning.complete();
        }

        int maximum() {
            if (!complete()) {
                throw new IllegalStateException("Random output arithmetic is incomplete or closed");
            }
            return planning.maximum();
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed random output arithmetic or negative work");
            }
            int used = 0;
            try {
                while (!complete() && used < budget) {
                    if (planning != null) {
                        used += planning.advance(budget - used);
                    } else if (outputIndex < definition.outputs().size()) {
                        used++;
                        var output = definition.outputs().get(outputIndex++);
                        outputs.add(
                                new RecipeCandidate.Output<>(
                                        new StackIdentity(output.ingredientStack(), output.selector()),
                                        output.amount(),
                                        output.parallelUnaffected(),
                                        output.ignoreOutputCheck()));
                    } else if (groupIndex < definition.ingredientArrays().randomOutputs().size()) {
                        used++;
                        var group = definition.ingredientArrays().randomOutputs().get(groupIndex);
                        if (alternatives == null) {
                            alternatives = new ArrayList<>();
                            choiceIndex = 0;
                            positiveWeight = false;
                        } else if (choiceIndex < group.alternatives().size()) {
                            var choice = group.alternatives().get(choiceIndex++);
                            alternatives.add(
                                    new Choice<>(
                                            new StackIdentity(choice.item().orElseThrow(), group.selector()),
                                            choice.minAmount(),
                                            choice.maxAmount(),
                                            choice.chance()));
                            positiveWeight |= choice.chance() > 0;
                        } else {
                            if (alternatives.isEmpty() || !Double.isFinite(group.chance()) || group.chance() < 0 || group.chance() > 1 || !positiveWeight) {
                                throw new IllegalArgumentException(
                                        "Random item outputs need candidates, a probability and positive total weight");
                            }
                            groups.add(
                                    new CapturedArithmeticGroup<>(
                                            Collections.unmodifiableList(alternatives),
                                            group.chance(),
                                            group.parallelUnaffected()));
                            alternatives = null;
                            groupIndex++;
                        }
                    } else {
                        used++;
                        planning = new ArithmeticPlanning<>(outputs, groups, limit, aggregate);
                        definition = null;
                        outputs = null;
                        groups = null;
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
            closed = true;
            definition = null;
            outputs = null;
            groups = null;
            alternatives = null;
            if (planning != null) {
                planning.close();
                planning = null;
            }
        }
    }

    private record CapturedArithmeticGroup<K>(List<Choice<K>> alternatives, double chance, boolean parallelUnaffected)
            implements
            ArithmeticGroupView<K> {}

    /**
     * No draws or callbacks: each source row, choice, merge and bound uses owner
     * work.
     */
    static final class ArithmeticPlanning<K> implements AutoCloseable {

        private enum Phase {
            OUTPUTS,
            GROUPS,
            CHOICES,
            MERGE,
            BOUNDS,
            DONE
        }

        private List<RecipeCandidate.Output<K>> outputs;
        private List<? extends ArithmeticGroupView<K>> groups;
        private Map<K, Long> fixed = new HashMap<>();
        private Map<K, Long> scaled = new HashMap<>();
        private Map<K, Long> maxima;
        private Iterator<Map.Entry<K, Long>> entries;
        private final boolean aggregate;
        private int limit;
        private int outputIndex;
        private int groupIndex;
        private int choiceIndex;
        private Phase phase = Phase.OUTPUTS;
        private boolean closed;

        ArithmeticPlanning(List<RecipeCandidate.Output<K>> outputs, List<? extends ArithmeticGroupView<K>> groups, int limit, boolean aggregate) {
            this.outputs = List.copyOf(outputs);
            this.groups = List.copyOf(groups);
            this.limit = limit;
            this.aggregate = aggregate;
        }

        boolean complete() {
            return !closed && phase == Phase.DONE;
        }

        int maximum() {
            if (!complete()) {
                throw new IllegalStateException("Random output arithmetic is incomplete or closed");
            }
            return limit;
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed random output arithmetic or negative work");
            }
            int used = 0;
            try {
                while (!complete() && used < budget) {
                    used++;
                    switch (phase) {
                        case OUTPUTS -> {
                            if (outputIndex == outputs.size()) {
                                outputs = null;
                                phase = Phase.GROUPS;
                            } else {
                                var output = outputs.get(outputIndex++);
                                if (output.ignoreOutputCheck()) {
                                    if (aggregate && !output.parallelUnaffected()) {
                                        limit = (int) Math.min(limit, Long.MAX_VALUE / output.count());
                                    }
                                } else {
                                    (aggregate && output.parallelUnaffected() ? fixed : scaled)
                                            .merge(output.key(), output.count(), Math::addExact);
                                }
                            }
                        }
                        case GROUPS -> {
                            if (groupIndex == groups.size()) {
                                entries = scaled.entrySet().iterator();
                                phase = Phase.BOUNDS;
                            } else if (groups.get(groupIndex).chance() == 0) {
                                groupIndex++;
                            } else {
                                maxima = new HashMap<>();
                                choiceIndex = 0;
                                phase = Phase.CHOICES;
                            }
                        }
                        case CHOICES -> {
                            var choices = groups.get(groupIndex).alternatives();
                            if (choiceIndex == choices.size()) {
                                entries = maxima.entrySet().iterator();
                                phase = Phase.MERGE;
                            } else {
                                var choice = choices.get(choiceIndex++);
                                if (choice.weight() > 0) {
                                    maxima.merge(choice.key(), choice.maximum(), Math::max);
                                }
                            }
                        }
                        case MERGE -> {
                            if (entries.hasNext()) {
                                var entry = entries.next();
                                (aggregate && groups.get(groupIndex).parallelUnaffected() ? fixed : scaled)
                                        .merge(entry.getKey(), entry.getValue(), Math::addExact);
                            } else {
                                maxima = null;
                                entries = null;
                                groupIndex++;
                                phase = Phase.GROUPS;
                            }
                        }
                        case BOUNDS -> {
                            if (entries.hasNext()) {
                                var entry = entries.next();
                                limit = (int) Math
                                        .min(limit, (Long.MAX_VALUE - fixed.getOrDefault(entry.getKey(), 0L)) / entry.getValue());
                            } else {
                                phase = Phase.DONE;
                                release();
                            }
                        }
                        case DONE -> throw new IllegalStateException("Completed random output arithmetic");
                    }
                }
            } catch (ArithmeticException overflow) {
                limit = 0;
                phase = Phase.DONE;
                release();
            }
            return used;
        }

        private void release() {
            outputs = null;
            groups = null;
            fixed = null;
            scaled = null;
            maxima = null;
            entries = null;
        }

        @Override
        public void close() {
            closed = true;
            release();
        }
    }

    /**
     * Uses the caller's stream in group order: chance, weighted choice, then
     * amount. Zero-chance groups and fixed quantities consume no corresponding
     * draw.
     */
    static <K> long[] sample(Group<K> group, int instances, RandomSource random) {
        try (var cursor = new SampleCursor<>(group, instances, random)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
            return cursor.takeResult();
        }
    }

    private static double totalWeight(List<? extends Choice<?>> alternatives) {
        return alternatives.stream().mapToDouble(Choice::weight).sum();
    }

    /** Borrows the caller's stream; each draw and alternative visit costs work. */
    static final class SampleCursor<K> implements AutoCloseable {

        private enum Phase {
            WEIGHTS,
            CHANCE,
            CHOICE_DRAW,
            CHOICE_SCAN,
            RANGE,
            ACCUMULATE,
            DONE
        }

        private Group<K> group;
        private RandomSource random;
        private long[] amounts;
        private final int attempts;
        private Phase phase;
        private int weightIndex;
        private double sum;
        private double compensation;
        private double simpleSum;
        private double weight;
        private int attempt;
        private int choiceIndex;
        private int selectedIndex;
        private double selected;
        private long minimum;
        private long width;
        private long quantity;
        private boolean closed;

        SampleCursor(Group<K> group, int instances, RandomSource random) {
            if (instances < 1) {
                throw new IllegalArgumentException("Invalid random output instance count");
            }
            this.group = Objects.requireNonNull(group, "group");
            this.random = Objects.requireNonNull(random, "random");
            amounts = new long[group.alternatives().size()];
            attempts = group.parallelUnaffected() ? 1 : instances;
            phase = group.chance() == 0 ? Phase.DONE : Phase.WEIGHTS;
        }

        boolean complete() {
            return !closed && phase == Phase.DONE;
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed weighted output sampling or negative work");
            }
            int used = 0;
            try {
                while (!complete() && used < budget) {
                    used++;
                    switch (phase) {
                        case WEIGHTS -> addWeight();
                        case CHANCE -> {
                            if (group.chance() < 1 && random.nextDouble() >= group.chance()) {
                                nextAttempt();
                            } else {
                                phase = Phase.CHOICE_DRAW;
                            }
                        }
                        case CHOICE_DRAW -> {
                            selected = random.nextDouble() * weight;
                            choiceIndex = 0;
                            selectedIndex = -1;
                            phase = Phase.CHOICE_SCAN;
                        }
                        case CHOICE_SCAN -> scanChoice();
                        case RANGE -> drawQuantity();
                        case ACCUMULATE -> {
                            amounts[selectedIndex] = Math.addExact(amounts[selectedIndex], quantity);
                            nextAttempt();
                        }
                        default -> throw new IllegalStateException("Invalid weighted output sampling phase");
                    }
                }
                return used;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private void addWeight() {
            double value = group.alternatives().get(weightIndex++).weight();
            simpleSum += value;
            // Preserve the sequential DoubleStream.sum compensation used by the
            // original weighted selection, including its final subtraction.
            double corrected = value - compensation;
            double next = sum + corrected;
            compensation = (next - sum) - corrected;
            sum = next;
            if (weightIndex == group.alternatives().size()) {
                weight = sum - compensation;
                if (Double.isNaN(weight) && Double.isInfinite(simpleSum)) {
                    weight = simpleSum;
                }
                phase = Phase.CHANCE;
            }
        }

        private void scanChoice() {
            var choice = group.alternatives().get(choiceIndex++);
            if (choice.weight() > 0) {
                selectedIndex = choiceIndex - 1;
                selected -= choice.weight();
            }
            if ((choice.weight() > 0 && selected < 0) || choiceIndex == group.alternatives().size()) {
                var selectedChoice = group.alternatives().get(selectedIndex);
                minimum = selectedChoice.minimum();
                if (minimum == selectedChoice.maximum()) {
                    quantity = minimum;
                    phase = Phase.ACCUMULATE;
                } else {
                    width = selectedChoice.maximum() - minimum + 1;
                    phase = Phase.RANGE;
                }
            }
        }

        private void drawQuantity() {
            long draw = random.nextLong();
            if (width <= 0) {
                quantity = draw & Long.MAX_VALUE;
                phase = Phase.ACCUMULATE;
                return;
            }
            long bits = draw >>> 1;
            long value = bits % width;
            if (bits - value + width - 1 >= 0) {
                quantity = minimum + value;
                phase = Phase.ACCUMULATE;
            }
        }

        private void nextAttempt() {
            phase = ++attempt == attempts ? Phase.DONE : Phase.CHANCE;
        }

        long[] takeResult() {
            if (!complete() || amounts == null) {
                throw new IllegalStateException("Weighted output sampling is incomplete or consumed");
            }
            var result = amounts;
            amounts = null;
            return result;
        }

        @Override
        public void close() {
            closed = true;
            group = null;
            random = null;
            amounts = null;
        }
    }

    private static <K> Group<K> describe(IngredientArrayData.Group group, Function<IngredientArrayData.Choice, K> key) {
        return new Group<>(
                group.alternatives().stream()
                        .map(choice -> new Choice<>(key.apply(choice), choice.minAmount(), choice.maxAmount(), choice.chance()))
                        .toList(),
                group.chance(),
                group.parallelUnaffected());
    }

    static boolean needsOutputPlaceholder(CompoundTag definition, ListTag outputs) {
        var chemicals = definition.getCompound("chemicals");
        return outputs.isEmpty() && definition.getLong("energy_output_per_tick") == 0 && definition.getList("fluid_outputs", Tag.TAG_COMPOUND).isEmpty() && definition.getList("fluid_per_tick_outputs", Tag.TAG_COMPOUND).isEmpty() && chemicals.getList("outputs", Tag.TAG_COMPOUND).isEmpty() && chemicals.getList("per_tick_outputs", Tag.TAG_COMPOUND).isEmpty() && definition.getList("triggered_resources", Tag.TAG_COMPOUND).stream()
                .noneMatch(row -> ((CompoundTag) row).getString("io").equals("output"));
    }

    /** Mutates only the caller's detached prospective run, before paid start. */
    static void freeze(CompoundTag definition, long seed, int instances, HolderLookup.Provider registries) {
        try (var cursor = new FreezeCursor(definition, seed, instances, registries)) {
            while (!cursor.complete()) {
                cursor.advance(Integer.MAX_VALUE);
            }
        }
    }

    /**
     * Borrows a private prospective definition until completion. Decoding and
     * defensive setup copies are synchronous; group draws, alternative scans,
     * output rows and callback encoding consume the caller's remaining work.
     * Partial results never change the borrowed definition.
     */
    static final class FreezeCursor implements AutoCloseable {

        private enum Phase {
            GROUP,
            SAMPLE,
            APPEND,
            PLACEHOLDER,
            CALLBACKS,
            PUBLISH,
            DONE
        }

        private CompoundTag definition;
        private List<IngredientArrayData.Group> groups;
        private ListTag outputs;
        private List<RecipeScriptOptions.ItemCallbacks> callbacks;
        private ListTag encodedCallbacks = new ListTag();
        private HolderLookup.Provider registries;
        private RandomSource random;
        private final int instances;
        private SampleCursor<IngredientArrayData.Choice> sampling;
        private long[] amounts;
        private int groupIndex;
        private int choiceIndex;
        private int callbackIndex;
        private Phase phase;
        private boolean closed;

        FreezeCursor(CompoundTag definition, long seed, int instances, HolderLookup.Provider registries) {
            this.instances = instances;
            if (!definition.contains("random_item_outputs", Tag.TAG_LIST)) {
                phase = Phase.DONE;
                return;
            }
            this.definition = definition;
            this.registries = registries;
            groups = IngredientArrayData.Group.CODEC.listOf()
                    .parse(registries.createSerializationContext(NbtOps.INSTANCE), definition.get("random_item_outputs"))
                    .getOrThrow();
            outputs = definition.getList("outputs", Tag.TAG_COMPOUND).copy();
            callbacks = new ArrayList<>(
                    RecipeScriptOptions.CODEC.codec().parse(NbtOps.INSTANCE, definition).getOrThrow().itemCallbacks());
            random = RandomSource.create(seed ^ OUTPUT_SEED);
            phase = Phase.GROUP;
        }

        boolean complete() {
            return !closed && phase == Phase.DONE;
        }

        int advance(int budget) {
            if (closed || budget < 0) {
                throw new IllegalArgumentException("Closed weighted output freeze or negative work");
            }
            int used = 0;
            try {
                while (!complete() && used < budget) {
                    if (phase == Phase.SAMPLE) {
                        used += sampling.advance(budget - used);
                        if (sampling.complete()) {
                            amounts = sampling.takeResult();
                            sampling.close();
                            sampling = null;
                            choiceIndex = 0;
                            phase = Phase.APPEND;
                        }
                        continue;
                    }
                    used++;
                    switch (phase) {
                        case GROUP -> {
                            if (groupIndex == groups.size()) {
                                phase = Phase.PLACEHOLDER;
                            } else {
                                sampling = new SampleCursor<>(describe(groups.get(groupIndex), Function.identity()), instances, random);
                                phase = Phase.SAMPLE;
                            }
                        }
                        case APPEND -> appendChoice();
                        case PLACEHOLDER -> {
                            if (!groups.isEmpty() && needsOutputPlaceholder(definition, outputs)) {
                                var group = groups.getFirst();
                                var row = frozenRow(group.alternatives().getFirst(), 1, group.selector(), registries);
                                row.putDouble("chance", 0);
                                outputs.add(row);
                            }
                            phase = callbacks.isEmpty() ? Phase.PUBLISH : Phase.CALLBACKS;
                        }
                        case CALLBACKS -> {
                            encodedCallbacks.add(
                                    RecipeScriptOptions.ItemCallbacks.CODEC.encodeStart(NbtOps.INSTANCE, callbacks.get(callbackIndex++))
                                            .getOrThrow());
                            if (callbackIndex == callbacks.size()) {
                                phase = Phase.PUBLISH;
                            }
                        }
                        case PUBLISH -> {
                            definition.put("outputs", outputs);
                            definition.remove("random_item_outputs");
                            if (!callbacks.isEmpty()) {
                                definition.put("item_callbacks", encodedCallbacks);
                            }
                            phase = Phase.DONE;
                            release();
                        }
                        default -> throw new IllegalStateException("Invalid weighted output freeze phase");
                    }
                }
                return used;
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private void appendChoice() {
            var group = groups.get(groupIndex);
            long quantity = amounts[choiceIndex];
            if (quantity > 0) {
                var choice = group.alternatives().get(choiceIndex);
                var row = frozenRow(choice, quantity, group.selector(), registries);
                if (!choice.modifiers().isEmpty()) {
                    callbacks.add(
                            new RecipeScriptOptions.ItemCallbacks(
                                    RecipeModifier.Io.OUTPUT,
                                    outputs.size(),
                                    Optional.empty(),
                                    choice.modifiers()));
                }
                outputs.add(row);
            }
            if (++choiceIndex == amounts.length) {
                amounts = null;
                groupIndex++;
                phase = Phase.GROUP;
            }
        }

        private void release() {
            if (sampling != null) {
                sampling.close();
                sampling = null;
            }
            definition = null;
            groups = null;
            outputs = null;
            callbacks = null;
            encodedCallbacks = null;
            registries = null;
            random = null;
            amounts = null;
        }

        @Override
        public void close() {
            closed = true;
            release();
        }
    }

    private static CompoundTag frozenRow(IngredientArrayData.Choice choice, long amount, String selector, HolderLookup.Provider registries) {
        var row = new CompoundTag();
        row.put(
                "stack",
                ItemStack.SINGLE_ITEM_CODEC
                        .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), choice.item().orElseThrow())
                        .getOrThrow());
        row.putLong("amount", amount);
        // Amount already includes every selected instance; finish must not scale it
        // again.
        row.putBoolean("parallel_unaffected", true);
        row.putString("selector", selector);

        return row;
    }
}
